package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.cancelOrder;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.deliverPackage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.removeProductItem;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.switchTwoConsumersPerQueue;
import static io.eventdriven.testing.messaging.HeldMessages.theHandlerIsHeld;
import static io.eventdriven.testing.messaging.HeldMessages.theMessageIsDelayed;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class OrderingScenarioTests extends ScenarioSpecification {
    private static final Scenario scenario = Scenarios.named("ordering");
    private static final Scenario.NamedCustomer gaby = scenario.customer("Gaby").orElseThrow();
    private static final Scenario.NamedCustomer hugo = scenario.customer("Hugo").orElseThrow();
    private static final Scenario.NamedCustomer ivy = scenario.customer("Ivy").orElseThrow();
    private static final Scenario.NamedCustomer igor = scenario.customer("Igor").orElseThrow();

    private final TestStep workshopRuns = theWorkshopRuns("ordering");

    @Autowired
    private FaultTimings timings;

    @AfterEach
    void goBackToOneConsumerPerQueue() {
        if (faultyBus.consumersPerQueue() == 2) faultyBus.consumersPerQueue(1);
    }

    @Test
    public void gabysPaymentIsRecordedWhileHerStockReservationIsStillDelayed() {
        var gabysPurchase = purchaseOf(gaby);
        var gabysCart = scenario(workshopRuns, gabysPurchase.cart());
        var gabysCheckedOutCart = scenario(gabysCart, waitingForNothing(gabysPurchase.checkOut()));
        var gabysOrderWithOpenCheckout =
                scenario(gabysCheckedOutCart, waitingForNothing(gabysPurchase.untilTheCheckoutSessionIsOpen()));
        var gabysOrderWithTheStockDelayed = scenario(gabysOrderWithOpenCheckout, theMessageIsDelayed(faultyBus));

        given(gabysOrderWithTheStockDelayed)
                .when(payOnTheCheckoutPage(gabysPurchase.paymentId(), card))
                .then(outcome -> assertThat(
                                typesOf(streamOf(gabysPurchase.streams().get(1))))
                        .contains("OrderPaymentAuthorized")
                        .doesNotContain("OrderStockReserved"));
    }

    @Test
    public void gabysOrderIsConfirmedOnceTheDelayedStockReservationArrives() {
        var gabysPurchase = purchaseOf(gaby);
        var gabysCart = scenario(workshopRuns, gabysPurchase.cart());
        var gabysCheckedOutCart = scenario(gabysCart, waitingForNothing(gabysPurchase.checkOut()));
        var gabysOrderWithOpenCheckout =
                scenario(gabysCheckedOutCart, waitingForNothing(gabysPurchase.untilTheCheckoutSessionIsOpen()));
        var gabysOrderWithTheStockDelayed = scenario(gabysOrderWithOpenCheckout, theMessageIsDelayed(faultyBus));
        var gabysPaidOrder =
                scenario(gabysOrderWithTheStockDelayed, payOnTheCheckoutPage(gabysPurchase.paymentId(), card));

        given(gabysPaidOrder).when(time.passes(timings.stockReservedDelay())).then(outcome -> {
            var order = typesOf(streamOf(gabysPurchase.streams().get(1)));
            assertThat(order).containsSubsequence("OrderPaymentAuthorized", "OrderStockReserved", "OrderConfirmed");
            assertThat(order).containsOnlyOnce("OrderConfirmed");
            assertThat(startOf(handling(gabysPurchase, "PaymentAuthorized", "orders-payments-responses")))
                    .isBefore(startOf(handling(gabysPurchase, "StockReserved", "orders-shipments-responses")));
        });
    }

    @Test
    public void hugosCancelThenPayEndsWithTheHoldReleased() {
        var hugosPurchase = purchaseOf(hugo);
        var hugosOrderWithOpenCheckout = scenario(workshopRuns, hugosPurchase.waitingForThePayment());
        var hugosCanceledOrder =
                scenario(hugosOrderWithOpenCheckout, cancelOrder(hugosPurchase.customerId(), hugosPurchase.orderId()));

        given(hugosCanceledOrder)
                .when(payOnTheCheckoutPage(hugosPurchase.paymentId(), card))
                .then(
                        outcome -> {
                            var order = streamOf(hugosPurchase.streams().get(1));
                            assertThat(typesOf(order))
                                    .containsSubsequence("OrderCanceled", "OrderPaymentReleaseRequested");
                            assertThat(dataOf(order, "OrderCanceled")
                                            .path("paymentStatus")
                                            .asString())
                                    .isEqualTo("NotAuthorized");
                            assertThat(typesOf(streamOf(hugosPurchase.streams().get(2))))
                                    .containsSubsequence("PaymentAuthorized", "PaymentCanceled");
                            assertThat(startOf(spanNamed(hugosPurchase, "handle RecordOrderPaymentAuthorization")))
                                    .isBeforeOrEqualTo(startOf(spanNamed(hugosPurchase, "handle CancelPayment")));
                        },
                        expectMetric(
                                "eventdriven.event.appending.count",
                                Map.of("eventdriven.event.type", "OrderClosedUnpaid"),
                                0),
                        expectMetric(
                                "eventdriven.event.appending.count",
                                Map.of("eventdriven.event.type", "PaymentAuthorizationExpired"),
                                0));
    }

    @Test
    public void ivysLateReservationIsReleased() {
        var ivysPurchase = purchaseOf(ivy);
        var ivysCart = scenario(workshopRuns, ivysPurchase.cart());
        var ivysCheckedOutCart = scenario(ivysCart, waitingForNothing(ivysPurchase.checkOut()));
        var ivysPlacedOrder = scenario(ivysCheckedOutCart, waitingForNothing(ivysPurchase.untilTheOrderIsPlaced()));
        var ivysCanceledOrder = scenario(
                ivysPlacedOrder,
                waitingForNothing(cancelOrder(ivysPurchase.customerId(), ivysPurchase.orderId())),
                theMessageIsDelayed(faultyBus));

        given(ivysCanceledOrder).when(time.passes(timings.stockReservedDelay())).then(outcome -> {
            var order = streamOf(ivysPurchase.streams().get(1));
            assertThat(typesOf(order)).containsSubsequence("OrderCanceled", "OrderStockReleaseRequested");
            assertThat(dataOf(order, "OrderCanceled").path("shipmentStatus").asString())
                    .isEqualTo("NotReserved");
            assertThat(typesOf(streamOf(ivysPurchase.streams().get(3))))
                    .containsExactly("StockReserved", "StockReleased");
            assertThat(startOf(spanNamed(ivysPurchase, "handle RecordOrderStockReservation")))
                    .isBeforeOrEqualTo(startOf(spanNamed(ivysPurchase, "handle ReleaseStock")));
        });
    }

    @Test
    public void theStreamPositionOfACartHasNoGaps() {
        var purchase = anotherCustomersPurchase();

        given(cartChangedBetweenAnotherCustomersChanges(purchase))
                .when(checkOut(purchase.customerId(), weakETag(2)))
                .then(outcome -> {
                    var positions = streamOf(purchase.streams().getFirst()).stream()
                            .map(event -> ((Number) event.get("stream_position")).longValue())
                            .toList();

                    for (var position = 1; position < positions.size(); position++)
                        assertThat(positions.get(position)).isEqualTo(positions.get(position - 1) + 1);
                });
    }

    @Test
    public void theGlobalPositionOfACartHasGapsWhereOtherStreamsWrote() {
        var purchase = anotherCustomersPurchase();

        given(cartChangedBetweenAnotherCustomersChanges(purchase))
                .when(checkOut(purchase.customerId(), weakETag(2)))
                .then(outcome -> {
                    var positions = streamOf(purchase.streams().getFirst()).stream()
                            .map(event -> ((Number) event.get("global_position")).longValue())
                            .toList();

                    assertThat(positions.getLast() - positions.getFirst()).isGreaterThan(positions.size() - 1L);
                });
    }

    @Test
    public void everySubscriptionStoresBothItsTransactionAndItsPosition() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.cart()))
                .when(purchase.checkOut())
                .then(outcome -> assertThat(stored("select processor_id from processor_checkpoints"
                                + " where last_processed_transaction_id is null or last_processed_position is null"))
                        .isEmpty());
    }

    @Test
    public void rolledBackAppendsLeaveGapsInTheGlobalPositionButNoneInAnyStream() {
        var purchase = anotherCustomersPurchase();
        var purchaseWithMinutesPassing =
                scenario(workshopRuns, purchase.waitingForThePayment(), time.passes(Duration.ofMinutes(3)));

        given(purchaseWithMinutesPassing)
                .when(payOnTheCheckoutPage(purchase.paymentId(), card))
                .then(outcome -> {
                    var positions = stored("select count(*) as events, max(global_position) - min(global_position) + 1"
                                    + " as span from messages")
                            .getFirst();
                    assertThat(((Number) positions.get("span")).longValue())
                            .isGreaterThanOrEqualTo(((Number) positions.get("events")).longValue() + 3);
                    assertThat(stored("select stream_id from messages group by stream_id"
                                    + " having max(stream_position) + 1 <> count(*) or min(stream_position) <> 0"))
                            .isEmpty();
                });
    }

    @Test
    public void theCartSendsOneSummaryEventForItsChanges() {
        var purchase = anotherCustomersPurchase();

        given(cartChangedBetweenAnotherCustomersChanges(purchase))
                .when(checkOut(purchase.customerId(), weakETag(2)))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(purchase.streams().getFirst())))
                            .containsExactly(
                                    "ProductItemAddedToShoppingCart",
                                    "ProductItemAddedToShoppingCart",
                                    "ProductItemRemovedFromShoppingCart",
                                    "ShoppingCartCheckedOut");
                    assertThat(recordsAbout(
                                    "shopping_carts-external", purchase.cartId().value()))
                            .singleElement()
                            .satisfies(record -> assertThat(KafkaTopics.header(record, "__TypeId__"))
                                    .endsWith("ShoppingCartCheckedOut"));
                });
    }

    @Test
    public void igorsSendIsHeldAndTheMessagesBehindItWait() {
        var igorsPurchase = purchaseOf(igor);
        var anotherPurchase = anotherCustomersPurchase();
        var paidOrders = scenario(workshopRuns, igorsPurchase.paid(), anotherPurchase.paid());
        var igorsPackageSentAndDelivered = scenario(
                paidOrders,
                sendPackage(igorsPurchase.orderId()),
                deliverPackage(igorsPurchase.orderId()),
                theHandlerIsHeld(faultyBus));

        given(igorsPackageSentAndDelivered)
                .when(sendPackage(anotherPurchase.orderId()))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(igorsPurchase.streams().get(3))))
                            .doesNotContain("PackageWasSent");
                    assertThat(typesOf(streamOf(anotherPurchase.streams().get(3))))
                            .doesNotContain("PackageWasSent");
                });
    }

    @Test
    public void igorsDeliveryIsHandledAfterTheSlowSendAndBeforeTheMessagesBehindIt() {
        var igorsPurchase = purchaseOf(igor);
        var anotherPurchase = anotherCustomersPurchase();
        var paidOrders = scenario(workshopRuns, igorsPurchase.paid(), anotherPurchase.paid());
        var igorsPackageSentAndDelivered = scenario(
                paidOrders,
                sendPackage(igorsPurchase.orderId()),
                deliverPackage(igorsPurchase.orderId()),
                sendPackage(anotherPurchase.orderId()),
                theHandlerIsHeld(faultyBus));

        given(igorsPackageSentAndDelivered)
                .when(time.passes(timings.slowSend()))
                .then(outcome -> {
                    var igors = streamOf(igorsPurchase.streams().get(3));
                    var others = streamOf(anotherPurchase.streams().get(3));

                    assertThat(typesOf(igors)).endsWith("PackageWasSent", "PackageWasDelivered");
                    assertThat(typesOf(others)).contains("PackageWasSent");
                    assertThat(globalPositionOf(igors, "PackageWasSent"))
                            .isLessThan(globalPositionOf(others, "PackageWasSent"));
                });
    }

    @Test
    public void twoConsumersKeepAKeyOnOnePartition() {
        var purchase = anotherCustomersPurchase();
        var completedWithTwoConsumers = scenario(workshopRuns, switchTwoConsumersPerQueue(true), purchase.completed());

        given(completedWithTwoConsumers)
                .when(deliverPackage(purchase.orderId()))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(purchase.streams().get(1)))).contains("OrderConfirmed");
                    var partitionsOfEachKey = recordsAbout(
                                    "shipments-internal", purchase.shipmentId().value())
                            .stream()
                            .collect(Collectors.groupingBy(
                                    ConsumerRecord::key,
                                    Collectors.mapping(ConsumerRecord::partition, Collectors.toSet())));
                    assertThat(partitionsOfEachKey.values())
                            .isNotEmpty()
                            .allSatisfy(partitions -> assertThat(partitions).hasSize(1));
                });
    }

    @Test
    public void igorsDeliveryKeepsItsPartitionWithTwoConsumers() {
        var igorsPurchase = purchaseOf(igor);
        var paidWithTwoConsumers = scenario(workshopRuns, switchTwoConsumersPerQueue(true), igorsPurchase.paid());
        var igorsPackageSentAndDelivered = scenario(
                paidWithTwoConsumers,
                sendPackage(igorsPurchase.orderId()),
                deliverPackage(igorsPurchase.orderId()),
                theHandlerIsHeld(faultyBus));

        given(igorsPackageSentAndDelivered)
                .when(time.passes(timings.slowSend()))
                .then(outcome -> {
                    assertThat(typesOf(streamOf(igorsPurchase.streams().get(3))))
                            .endsWith("PackageWasSent", "PackageWasDelivered");
                    var records = recordsAbout(
                            "shipments-internal", igorsPurchase.shipmentId().value());
                    assertThat(records).hasSizeGreaterThanOrEqualTo(2);
                    assertThat(records.stream().map(ConsumerRecord::partition).distinct())
                            .hasSize(1);
                    assertThat(records.stream().map(ConsumerRecord::key).distinct())
                            .hasSize(1);
                });
    }

    private TestStep[] cartChangedBetweenAnotherCustomersChanges(Purchase purchase) {
        var neighbour = anotherCustomersPurchase();
        var shoes = UUID.randomUUID();
        var shirt = UUID.randomUUID();

        return scenario(
                workshopRuns,
                addProductItem(purchase.customerId(), shoes, 1),
                addProductItem(neighbour.customerId(), shoes, 1),
                addProductItem(purchase.customerId(), shirt, 1),
                addProductItem(neighbour.customerId(), shirt, 1),
                removeProductItem(purchase.customerId(), shoes, 1, weakETag(1)));
    }

    private static long globalPositionOf(List<Map<String, Object>> events, String type) {
        return events.stream()
                .filter(event -> typeOf(event).equals(type))
                .map(event -> ((Number) event.get("global_position")).longValue())
                .findFirst()
                .orElseThrow();
    }

    private List<ConsumerRecord<String, byte[]>> recordsAbout(String topic, String text) {
        return KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), topic).stream()
                .filter(record -> new String(record.value(), StandardCharsets.UTF_8).contains(text))
                .toList();
    }
}
