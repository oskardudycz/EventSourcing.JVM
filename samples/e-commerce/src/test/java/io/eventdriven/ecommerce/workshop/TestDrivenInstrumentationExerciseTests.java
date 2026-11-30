package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.Time;
import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.orders.OrderCommand.RecordOrderPaymentAuthorization;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import io.eventdriven.ecommerce.payments.PaymentEvent;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentAuthorized;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import io.eventdriven.testing.tracing.InMemorySpansConfiguration;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import({OutsideWorld.class, InMemorySpansConfiguration.class, RecordedEventsConfiguration.class})
public class TestDrivenInstrumentationExerciseTests extends ApiE2ESpecification {
    private static final Duration authorizationValidity = Duration.ofDays(7);

    @Autowired
    private Time time;

    @Autowired
    private MessageFaults messageFaults;

    private final UUID customerId = UUID.randomUUID();
    private final ShoppingCart.Id cartId = ShoppingCart.Id.of(customerId, 1);
    private final Order.Id orderId = Order.Id.derivedFrom(cartId.value());
    private final Payment.Id paymentId = Payment.Id.derivedFrom(orderId.value());
    private OffsetDateTime now;
    private TestStep[] orderWithOpenCheckout;

    @BeforeEach
    void describeThePurchase() {
        now = time.now();
        orderWithOpenCheckout = scenario(
                addProductItem(customerId, UUID.randomUUID(), 1),
                checkOut(customerId, weakETag(0)),
                payNow(customerId, orderId, paymentId));
    }

    @Test
    public void withoutTraceparentTheFullTraceTreeFailsWhileTheCorrelatedTraceAndCausationChecksPass() {
        given(scenario(orderWithOpenCheckout, theTraceparentIsRemovedFromThePaymentAnswersOf(customerId)))
                .when(providerConfirms())
                .then(
                        outcome -> assertThatThrownBy(
                                        () -> expectTrace(theFullTraceTree()).verify(outcome))
                                .isInstanceOf(AssertionError.class)
                                .hasMessageContaining("No span 'handle RequestFulfillment'"),
                        expectCorrelatedTrace(),
                        expectCausation(appended(
                                new PaymentEvent.PaymentAuthorized(paymentId, now, now.plus(authorizationValidity)),
                                published(
                                        new PaymentAuthorized(orderId.value(), paymentId, now),
                                        sent(new RecordOrderPaymentAuthorization(orderId, paymentId, now))))));
    }

    @Test
    public void theTestStepRemovesTheTraceparentOnlyFromThePurchaseOfTheTest() {
        var anotherCustomerId = UUID.randomUUID();
        var anotherOrderId =
                Order.Id.derivedFrom(ShoppingCart.Id.of(anotherCustomerId, 1).value());
        var anotherPaymentId = Payment.Id.derivedFrom(anotherOrderId.value());
        var anotherOrderWithOpenCheckout = scenario(
                addProductItem(anotherCustomerId, UUID.randomUUID(), 1),
                checkOut(anotherCustomerId, weakETag(0)),
                payNow(anotherCustomerId, anotherOrderId, anotherPaymentId));

        given(scenario(theTraceparentIsRemovedFromThePaymentAnswersOf(customerId), anotherOrderWithOpenCheckout))
                .when(publish(new ConfirmPaymentAuthorization(anotherPaymentId, now.plus(authorizationValidity))))
                .then(expectTrace(theFullTraceTree()), expectCorrelatedTrace());
    }

    @Test
    public void withTheTraceparentTheFullTraceTreeAndTheCorrelatedTraceChecksPass() {
        given(orderWithOpenCheckout)
                .when(providerConfirms())
                .then(expectTrace(theFullTraceTree()), expectCorrelatedTrace());
    }

    private static ExpectedSpan theFullTraceTree() {
        return span(
                "http post /customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session",
                span("handle ConfirmPaymentAuthorization", span("handle RequestFulfillment")));
    }

    private TestStep providerConfirms() {
        return publish(new ConfirmPaymentAuthorization(paymentId, now.plus(authorizationValidity)));
    }

    private TestStep theTraceparentIsRemovedFromThePaymentAnswersOf(UUID customer) {
        return (TestAction) () -> messageFaults.switchOn(
                new RemoveTraceContext(MessageMatch.of(PaymentExternalEvent.class, customer.toString())));
    }
}
