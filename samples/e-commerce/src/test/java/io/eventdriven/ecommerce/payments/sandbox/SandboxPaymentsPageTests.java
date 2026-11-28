package io.eventdriven.ecommerce.payments.sandbox;

import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.payments.PaymentRequests.*;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.SEE_OTHER;

import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.shoppingcarts.pricing.ChangeablePrices;
import io.eventdriven.testing.api.ApiE2ESpecification;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** The sandbox payments page, where a person sees what the shop asked the payment provider and switches faults. */
@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(OutsideWorld.class)
public class SandboxPaymentsPageTests extends ApiE2ESpecification {
    @Autowired
    private SandboxPaymentGateway paymentGateway;

    private final UUID customerId = UUID.randomUUID();
    private final Order.Id orderId =
            Order.Id.derivedFrom(ShoppingCart.Id.of(customerId, 1).value());
    private final Payment.Id paymentId = Payment.Id.derivedFrom(orderId.value());

    private final double amount = 2 * ChangeablePrices.defaultUnitPrice;
    private final TestStep[] paidOrder = {
        addProductItem(customerId, UUID.randomUUID(), 2),
        checkOut(customerId, weakETag(0)),
        payNow(customerId, orderId, paymentId),
        publish(new ConfirmPaymentAuthorization(paymentId, OffsetDateTime.now().plusDays(7)))
    };

    @Nested
    public class PaymentsPage {
        @Test
        public void thePageListsTheCallsOfEachPayment() {
            given(scenario(paidOrder, sendPackage(orderId)))
                    .when(sandboxPaymentsPage())
                    .then(expectResponse(
                            OK, htmlContaining(paymentId.tail(), "checkout-session:", "capture:%s".formatted(amount))));
        }

        @Test
        public void aPaymentWithAFaultSwitchedOnOffersToSwitchItOff() {
            given(scenario(paidOrder, providerRefusesTheFirstCaptureOf(paymentId)))
                    .when(sandboxPaymentsPage())
                    .then(expectResponse(
                            OK,
                            htmlContaining(
                                    "/sandbox/payments/%s/faults/RefuseTheFirstCapture".formatted(paymentId.tail()),
                                    "Switch off: RefuseTheFirstCapture")));
        }
    }

    @Nested
    public class SwitchingAFault {
        @Test
        public void switchingAFaultOnReturnsToThePaymentsPage() {
            given(paidOrder)
                    .when(providerRefusesTheFirstCaptureOf(paymentId))
                    .then(
                            expectResponse(SEE_OTHER, redirectsTo(sandboxPayments)),
                            outcome -> assertThat(paymentGateway.faultsOf(paymentId))
                                    .containsExactly(SandboxPaymentGateway.Fault.RefuseTheFirstCapture));
        }

        @Test
        public void switchingAFaultOffRestoresTheNormalAnswer() {
            given(scenario(paidOrder, providerIsUnreachableFor(paymentId)))
                    .when(switchPaymentFault(paymentId, SandboxPaymentGateway.Fault.Unreachable, false))
                    .then(outcome ->
                            assertThat(paymentGateway.faultsOf(paymentId)).isEmpty());
        }
    }
}
