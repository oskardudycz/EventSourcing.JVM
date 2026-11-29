package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.cancelOrder;
import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.orders.OrderRequests.retryOrderPayment;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.ACCEPTED;
import static org.springframework.http.HttpStatus.PRECONDITION_FAILED;
import static org.springframework.http.HttpStatus.SEE_OTHER;

import io.eventdriven.ecommerce.Time;
import io.eventdriven.ecommerce.orders.OrderCommand.RecordOrderPaymentAuthorization;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentFailed;
import io.eventdriven.ecommerce.shoppingcarts.external.ShoppingCartExternalEvent.ShoppingCartCheckedOut;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class IdempotencyScenarioTests extends ScenarioSpecification {
    private final TestStep workshopRuns = theWorkshopRuns("idempotency");

    private static final Scenario.NamedCustomer chloe =
            Scenarios.named("idempotency").customer("Chloe").orElseThrow();
    private static final Duration paymentValidity = Duration.ofHours(24);

    @Autowired
    private Time time;

    @Test
    public void aRepeatedAuthorizationRecordAppendsNothing() {
        var purchase = anotherCustomersPurchase();
        var recorded = new AtomicReference<Object>();

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(payOnTheCheckoutPage(purchase.paymentId(), card))
                .then(outcome -> recorded.set(published(outcome, RecordOrderPaymentAuthorization.class)));

        given().when(publish(recorded.get()))
                .then(
                        expectNothingAppended(),
                        outcome -> assertThat(commandsHandled(purchase, "RecordOrderPaymentAuthorization"))
                                .as("versions before and after of each RecordOrderPaymentAuthorization")
                                .containsExactly(Map.entry("1", "3"), Map.entry("3", "3")));
    }

    @Test
    public void payNowTwiceOpensOneCheckoutSession() {
        var purchase = anotherCustomersPurchase();
        var firstSession = new AtomicReference<Object>();

        given(scenario(workshopRuns, purchase.checkedOut()))
                .when(payNow(purchase.customerId(), purchase.orderId(), purchase.paymentId()))
                .then(expectResponse(
                        SEE_OTHER,
                        satisfying(
                                response -> firstSession.set(response.headers().getLocation()))));

        given().when(payNow(purchase.customerId(), purchase.orderId(), purchase.paymentId()))
                .then(expectResponse(
                        SEE_OTHER,
                        satisfying(response ->
                                assertThat(response.headers().getLocation()).isEqualTo(firstSession.get()))));
    }

    @Test
    public void cancelingAConfirmedOrderAnswers202AndAppendsNothing() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.paid()))
                .when(cancelOrder(purchase.customerId(), purchase.orderId()))
                .then(
                        expectResponse(ACCEPTED),
                        expectNothingAppended(),
                        outcome ->
                                assertThat(eventsOf(purchase, "OrderConfirmed")).hasSize(1));
    }

    @Test
    public void aLateFailureForAnOldPaymentAppendsNothing() {
        var purchase = anotherCustomersPurchase();

        var orderWithTimedOutPayment = scenario(workshopRuns, purchase.checkedOut(), time.passes(paymentValidity));
        var orderPaidOnTheRetry = scenario(
                orderWithTimedOutPayment,
                retryOrderPayment(purchase.customerId(), purchase.orderId()),
                payNow(purchase.customerId(), purchase.orderId(), purchase.retriedPaymentId()),
                payOnTheCheckoutPage(purchase.retriedPaymentId(), card));

        given(orderPaidOnTheRetry)
                .when(publish(new PaymentFailed(purchase.orderId().value(), purchase.paymentId(), time.now())))
                .then(
                        expectNothingAppended(),
                        outcome ->
                                assertThat(eventsOf(purchase, "OrderConfirmed")).hasSize(1));
    }

    @Test
    public void aRepeatedCheckoutPlacesOneOrder() {
        var purchase = anotherCustomersPurchase();
        var checkedOut = new AtomicReference<Object>();

        given(scenario(workshopRuns, purchase.cart()))
                .when(purchase.checkOut())
                .then(outcome -> checkedOut.set(published(outcome, ShoppingCartCheckedOut.class)));

        given().when(publish(checkedOut.get()))
                .then(
                        expectNothingAppended(),
                        outcome -> assertThat(eventsOf(purchase, "OrderPlaced")).hasSize(1));
    }

    @Test
    public void chloesDuplicatedAuthorizationIsAbsorbed() {
        var chloesPurchase = purchaseOf(chloe);

        given(scenario(workshopRuns, chloesPurchase.paid()))
                .when(sendPackage(chloesPurchase.orderId()))
                .then(outcome -> {
                    var deliveries = spansOf(chloesPurchase).stream()
                            .filter(span -> span.getName().equals("handle PaymentAuthorized"))
                            .filter(this::isHandledFromTheBus)
                            .map(span -> attribute(span, "messaging.message.id"))
                            .toList();

                    assertThat(deliveries).as("deliveries of PaymentAuthorized").hasSize(2);
                    assertThat(deliveries.getFirst()).isEqualTo(deliveries.getLast());
                    assertThat(commandsHandled(chloesPurchase, "RecordOrderPaymentAuthorization"))
                            .containsExactlyInAnyOrder(Map.entry("1", "3"), Map.entry("3", "3"));
                    assertThat(eventsOf(chloesPurchase, "PaymentCaptured")).hasSize(1);
                });
    }

    @Test
    public void anotherCustomersAuthorizationComesOnce() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(payOnTheCheckoutPage(purchase.paymentId(), card))
                .then(outcome -> assertThat(spansOf(purchase).stream()
                                .filter(span -> span.getName().equals("handle PaymentAuthorized"))
                                .filter(this::isHandledFromTheBus))
                        .hasSize(1));
    }

    @Test
    public void aStaleCartCommandAnswers412() {
        var purchase = anotherCustomersPurchase();
        var cartWithTwoProducts = scenario(workshopRuns, purchase.cart());

        given(cartWithTwoProducts)
                .when(attempt(checkOut(purchase.customerId(), weakETag(0))))
                .then(expectResponse(PRECONDITION_FAILED));
    }

    private boolean isHandledFromTheBus(SpanData span) {
        return spans.getFinishedSpanItems().stream()
                .anyMatch(parent -> parent.getSpanId().equals(span.getParentSpanId())
                        && parent.getName().equals("orders-payments-responses process"));
    }
}
