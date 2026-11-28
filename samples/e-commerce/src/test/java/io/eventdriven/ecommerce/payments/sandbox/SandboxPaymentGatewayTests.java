package io.eventdriven.ecommerce.payments.sandbox;

import static io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway.Fault.RefuseEverythingAfterAuthorizing;
import static io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway.Fault.RefuseTheFirstCapture;
import static io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway.Fault.Unreachable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentCapture;
import io.eventdriven.ecommerce.payments.PaymentGateway;
import io.eventdriven.testing.messaging.DirectMessageBus;
import io.eventdriven.testing.messaging.MessageCatcher;
import io.eventdriven.testing.tracing.TestTracing;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

public class SandboxPaymentGatewayTests {
    private static final Duration authorizationHold = Duration.ofDays(7);
    private static final String cardThatPays = "4242 4242 4242 4242";

    private final OffsetDateTime now = OffsetDateTime.parse("2026-11-28T10:00:00Z");
    private final DirectMessageBus messageBus = new DirectMessageBus();
    private final MessageCatcher published = new MessageCatcher();
    private final MessageContext context = new TestTracing().messageContext();
    private final SandboxPaymentGateway sandbox =
            new SandboxPaymentGateway(messageBus, context, () -> now, authorizationHold);
    private final String customer = UUID.randomUUID().toString();
    private final String otherCustomer = UUID.randomUUID().toString();
    private final Payment.Id paymentId = Payment.Id.of(UUID.randomUUID());
    private final Payment.Id otherPaymentId = Payment.Id.of(UUID.randomUUID());

    public SandboxPaymentGatewayTests() {
        messageBus.use(envelope -> published.catchMessage(envelope.message()));
    }

    @Test
    public void refusingTheFirstCaptureRefusesOnlyThatPaymentsFirstCapture() {
        sandbox.switchOn(paymentId, RefuseTheFirstCapture);

        assertThatThrownBy(() -> sandbox.capture(paymentId, 10)).isInstanceOf(IllegalStateException.class);
        sandbox.capture(paymentId, 10);
        sandbox.capture(otherPaymentId, 10);

        published.shouldReceiveMessages(
                new ConfirmPaymentCapture(paymentId), new ConfirmPaymentCapture(otherPaymentId));
        assertThat(sandbox.faultsOf(paymentId)).isEmpty();
    }

    @Test
    public void refusingTheFirstCaptureOfACustomerRefusesOnlyTheFirstCaptureMadeForThatCustomer() {
        sandbox.switchOnForCustomer(customer, RefuseTheFirstCapture);

        assertThatThrownBy(() -> captureFor(customer, paymentId)).isInstanceOf(IllegalStateException.class);
        captureFor(otherCustomer, otherPaymentId);
        captureFor(customer, paymentId);

        published.shouldReceiveMessages(
                new ConfirmPaymentCapture(otherPaymentId), new ConfirmPaymentCapture(paymentId));
        assertThat(sandbox.isOnForCustomer(customer, RefuseTheFirstCapture)).isFalse();
    }

    @Test
    public void aCustomersFaultSwitchedOffStopsFailingTheirCalls() {
        sandbox.switchOnForCustomer(customer, Unreachable);
        sandbox.switchOffForCustomer(customer, Unreachable);

        captureFor(customer, paymentId);

        published.shouldReceiveMessages(new ConfirmPaymentCapture(paymentId));
    }

    @Test
    public void anUnreachablePaymentFailsItsCalls() {
        sandbox.switchOn(paymentId, Unreachable);

        assertThatThrownBy(() -> openCheckoutSession(paymentId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sandbox.expireCheckoutSession(paymentId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sandbox.capture(paymentId, 10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sandbox.cancel(paymentId)).isInstanceOf(IllegalStateException.class);
        openCheckoutSession(otherPaymentId);
        sandbox.expireCheckoutSession(otherPaymentId);
        sandbox.capture(otherPaymentId, 10);
        sandbox.cancel(otherPaymentId);

        published.shouldReceiveMessages(new ConfirmPaymentCapture(otherPaymentId));
    }

    @Test
    public void refusingEverythingAfterAuthorizingFailsTheCapture() {
        sandbox.switchOn(paymentId, RefuseEverythingAfterAuthorizing);
        var session = openCheckoutSession(paymentId);

        var outcome = sandbox.pay(sessionOf(session), cardThatPays);

        assertThat(outcome).isEqualTo(SandboxPaymentGateway.Outcome.Paid);
        assertThatThrownBy(() -> sandbox.capture(paymentId, 10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sandbox.cancel(paymentId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sandbox.expireCheckoutSession(paymentId)).isInstanceOf(IllegalStateException.class);
        sandbox.capture(otherPaymentId, 10);
        published.shouldReceiveMessages(
                new ConfirmPaymentAuthorization(paymentId, now.plus(authorizationHold)),
                new ConfirmPaymentCapture(otherPaymentId));
    }

    @Test
    public void switchingAFaultOffRestoresTheNormalAnswer() {
        sandbox.switchOn(paymentId, Unreachable);
        sandbox.switchOff(paymentId, Unreachable);

        sandbox.capture(paymentId, 10);

        published.shouldReceiveMessages(new ConfirmPaymentCapture(paymentId));
    }

    @Test
    public void theCheckoutSessionIdIsDerivedFromThePaymentId() {
        var session = openCheckoutSession(paymentId);

        assertThat(session.url()).isEqualTo(URI.create("/sandbox/checkout/" + paymentId.tail()));
        assertThat(sandbox.session(paymentId.tail()))
                .hasValueSatisfying(opened -> assertThat(opened.paymentId()).isEqualTo(paymentId));
    }

    @Test
    public void theSandboxRecordsEachCallOfAPayment() {
        openCheckoutSession(paymentId);
        sandbox.capture(paymentId, 10);
        sandbox.cancel(paymentId);
        sandbox.capture(otherPaymentId, 20);

        assertThat(sandbox.callsFor(paymentId))
                .containsExactly(
                        "checkout-session:25.0:/paid:/canceled:%s".formatted(now.plusMinutes(30)),
                        "capture:10.0",
                        "cancel");
        assertThat(sandbox.callsFor(otherPaymentId)).containsExactly("capture:20.0");
    }

    private PaymentGateway.CheckoutSession openCheckoutSession(Payment.Id payment) {
        return sandbox.createCheckoutSession(
                payment, 25, URI.create("/paid"), URI.create("/canceled"), now.plusMinutes(30));
    }

    private SandboxPaymentGateway.Session sessionOf(PaymentGateway.CheckoutSession session) {
        var path = session.url().getPath();
        return sandbox.session(path.substring(path.lastIndexOf('/') + 1)).orElseThrow();
    }

    private void captureFor(String customerId, Payment.Id payment) {
        try (var _ = context.forCustomer(customerId)) {
            sandbox.capture(payment, 10);
        }
    }
}
