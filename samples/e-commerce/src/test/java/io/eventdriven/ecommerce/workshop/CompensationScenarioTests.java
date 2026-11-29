package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.orders.OrderRequests.retryOrderPayment;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.rejectPackage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.OK;

import io.eventdriven.ecommerce.payments.PaymentCommand.ExpirePaymentAuthorization;
import io.eventdriven.ecommerce.payments.PaymentFacade;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shop.DemoProducts;
import io.eventdriven.testing.grafana.GrafanaApi;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public abstract class CompensationScenarioTests extends ScenarioSpecification {
    private final TestStep workshopRuns = theWorkshopRuns("compensation-and-deadlines");

    private static final Scenario scenario = Scenarios.named("compensation-and-deadlines");
    private static final Scenario.NamedCustomer jan = scenario.customer("Jan").orElseThrow();
    private static final Scenario.NamedCustomer jo = scenario.customer("Jo").orElseThrow();
    private static final Scenario.NamedCustomer kim = scenario.customer("Kim").orElseThrow();
    private static final Duration paymentValidity = Duration.ofHours(24);
    private static final Duration timeToPay = Duration.ofDays(7);
    private static final Duration authorizationValidity = Duration.ofDays(7);
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final GrafanaApi grafanaApi = new GrafanaApi(grafana);

    @Autowired
    private SandboxPaymentGateway paymentGateway;

    @Test
    public void anOutOfStockOrderOffersOnlyToCancelIt() {
        var purchase = anotherCustomersPurchase().of(DemoProducts.soldOut());

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(getOrderStatus(purchase.customerId(), purchase.orderId()))
                .then(expectResponse(
                        OK,
                        satisfying(response ->
                                assertThat(actionsOf(response.json())).containsExactly("CancelOrder"))));
    }

    @Test
    public void payingForAnOutOfStockOrderCancelsTheOrderAndThePayment() {
        var purchase = anotherCustomersPurchase().of(DemoProducts.soldOut());

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(payOnTheCheckoutPage(purchase.paymentId(), card))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(purchase.streams().get(1))))
                            .containsSubsequence("OrderShipmentFailed", "OrderCanceled");
                    assertThat(typesOf(streamOf(purchase.streams().get(2)))).contains("PaymentCanceled");
                    assertThat(paymentGateway.callsFor(purchase.paymentId())).contains("cancel");
                    assertThat(spansNamed(purchase, "handle CancelPayment")).isNotEmpty();
                });
    }

    @Test
    public void anOutOfStockOrderNobodyPaysForIsCanceledWhenThePaymentTimesOutWithNothingToCancel() {
        var purchase = anotherCustomersPurchase().of(DemoProducts.soldOut());

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(time.passes(paymentValidity))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(purchase.streams().get(1))))
                            .containsSubsequence("OrderShipmentFailed", "OrderCanceled");
                    assertThat(typesOf(streamOf(purchase.streams().get(2)))).doesNotContain("PaymentCanceled");
                    assertThat(spansNamed(purchase, "handle CancelPayment")).isEmpty();
                });
    }

    @Test
    public void aRejectedPackageCancelsTheOrderTheHoldAndTheStock() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.paid()))
                .when(rejectPackage(purchase.orderId()))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(purchase.streams().get(1))))
                            .containsSubsequence("OrderShipmentFailed", "OrderCanceled");
                    var canceled = dataOf(streamOf(purchase.streams().get(1)), "OrderCanceled");
                    assertThat(canceled.path("paymentStatus").asString()).isEqualTo("Authorized");
                    assertThat(canceled.path("shipmentStatus").asString()).isEqualTo("Reserved");
                    assertThat(spansNamed(purchase, "handle CancelPayment")).isNotEmpty();
                    assertThat(spansNamed(purchase, "handle ReleaseStock")).isNotEmpty();
                    assertThat(typesOf(streamOf(purchase.streams().get(3)))).endsWith("StockReleased");
                });
    }

    @Test
    public void jansFirstCaptureIsRefusedAndTheOrderWaitsForHimToPayAgain() {
        var jansPurchase = purchaseOf(jan);

        given(scenario(workshopRuns, jansPurchase.paid()))
                .when(sendPackage(jansPurchase.orderId()))
                .then(
                        outcome -> {
                            assertThat(typesOf(streamOf(jansPurchase.streams().get(2))))
                                    .contains("PaymentCaptureFailed");
                            assertThat(typesOf(streamOf(jansPurchase.streams().get(1))))
                                    .contains("OrderPaymentFailed");
                            assertThat(dataOf(streamOf(jansPurchase.streams().get(1)), "OrderPaymentFailed")
                                            .path("dueAt")
                                            .asString())
                                    .isNotBlank();
                        },
                        expectMetric(
                                "eventdriven.event.appending.count",
                                Map.of("eventdriven.event.type", "PaymentCaptureFailed"),
                                1),
                        grafanaApi.expectAlertRuleFiringWhenEvaluated("Capture failed"));
    }

    @Test
    public void jansOrderCompletesWhenHePaysAgain() {
        var jansPurchase = purchaseOf(jan);
        var jansRefusedCapture = scenario(workshopRuns, jansPurchase.paid(), sendPackage(jansPurchase.orderId()));
        var jansRetriedPayment = scenario(
                jansRefusedCapture,
                retryOrderPayment(jansPurchase.customerId(), jansPurchase.orderId()),
                payNow(jansPurchase.customerId(), jansPurchase.orderId(), jansPurchase.retriedPaymentId()));

        given(jansRetriedPayment)
                .when(payOnTheCheckoutPage(jansPurchase.retriedPaymentId(), card))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(PaymentFacade.mapToStreamId(jansPurchase.retriedPaymentId()))))
                            .contains("PaymentCaptured");
                    assertThat(eventsOf(jansPurchase, "OrderCompleted")).hasSize(1);
                });
    }

    @Test
    public void josUnpaidOrderIsClosedAndMoneyLostFiresForIt() {
        var josPurchase = purchaseOf(jo);

        given(scenario(workshopRuns, josPurchase.paid(), sendPackage(josPurchase.orderId())))
                .when(time.passes(timeToPay))
                .then(
                        outcome -> assertThat(eventsOf(josPurchase, "OrderClosedUnpaid"))
                                .hasSize(1),
                        expectMetric(
                                "eventdriven.event.appending.count",
                                Map.of("eventdriven.event.type", "OrderClosedUnpaid"),
                                1),
                        grafanaApi.expectAlertRuleFiringWhenEvaluated("Money lost"));
    }

    @Test
    public void kimsUndecidedPackageEndsInTheExpiry() {
        var kimsPurchase = purchaseOf(kim);

        given(scenario(workshopRuns, kimsPurchase.paid()))
                .when(time.passes(authorizationValidity))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(kimsPurchase.streams().get(2))))
                            .contains("PaymentAuthorizationExpired");
                    assertThat(typesOf(streamOf(kimsPurchase.streams().get(1)))).endsWith("OrderCanceled");
                    assertThat(dataOf(streamOf(kimsPurchase.streams().get(1)), "OrderCanceled")
                                    .path("reason")
                                    .asString())
                            .isNotBlank();
                    assertThat(dataOf(streamOf(kimsPurchase.streams().get(2)), "PaymentAuthorized")
                                    .path("captureBefore")
                                    .asString())
                            .isNotBlank();
                    assertThat(typesOf(streamOf(kimsPurchase.streams().get(3)))).endsWith("StockReleased");

                    var expiry = spansNamed(kimsPurchase, "handle ExpirePaymentAuthorization");
                    assertThat(expiry).isNotEmpty();
                    assertThat(expiry.getFirst().getTraceId())
                            .isEqualTo(spansNamed(kimsPurchase, "handle ConfirmPaymentAuthorization")
                                    .getFirst()
                                    .getTraceId());
                });
    }

    @Test
    public void aRepeatedExpiryAppendsNothing() {
        var kimsPurchase = purchaseOf(kim);
        var kimsExpiredOrder = scenario(workshopRuns, kimsPurchase.paid(), time.passes(authorizationValidity));

        given(kimsExpiredOrder)
                .when(publish(new ExpirePaymentAuthorization(kimsPurchase.paymentId(), time.now())))
                .then(expectNothingAppended());
    }

    @Test
    public void anEarlyExpiryAppendsNothing() {
        var early = anotherCustomersPurchase();

        given(scenario(workshopRuns, early.paid()))
                .when(publish(new ExpirePaymentAuthorization(early.paymentId(), time.now())))
                .then(expectNothingAppended());
    }

    @Test
    public void otherCustomersCapturesSucceedInTheSameScenario() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.completed()))
                .when(time.passes(Duration.ofMinutes(1)))
                .then(outcome ->
                        assertThat(eventsOf(purchase, "PaymentCaptured")).hasSize(1));
    }

    private static List<String> actionsOf(JsonNode order) {
        var actions = new ArrayList<String>();
        order.path("actions").forEach(action -> actions.add(action.asString()));
        return actions;
    }
}
