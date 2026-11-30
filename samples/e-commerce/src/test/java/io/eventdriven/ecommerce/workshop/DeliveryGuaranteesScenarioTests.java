package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.switchFault;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpStatus.ACCEPTED;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.HttpStatus.OK;

import io.eventdriven.ecommerce.shipments.ShipmentCommand.ReserveStock;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.grafana.GrafanaApi;
import io.eventdriven.testing.logging.CapturedLogs;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class DeliveryGuaranteesScenarioTests extends ScenarioSpecification {
    private final TestStep workshopRuns = theWorkshopRuns("delivery-guarantees");

    private static final Scenario scenario = Scenarios.named("delivery-guarantees");
    private static final Scenario.NamedCustomer dan = scenario.customer("Dan").orElseThrow();
    private static final Scenario.NamedCustomer eva = scenario.customer("Eva").orElseThrow();
    private static final Scenario.NamedCustomer finn = scenario.customer("Finn").orElseThrow();
    private static final String subscriptionLogger = "io.eventdriven.core.eventstore.postgresql.PostgreSQLSubscription";
    private static final GrafanaApi grafanaApi = new GrafanaApi(grafana);
    private static final Duration export = Duration.ofSeconds(1);
    private static final Duration lagLimit = TestDatabases.VIEWS_FALLING_BEHIND_LAG_LIMIT;
    private static final Duration lagHeldFor = TestDatabases.VIEWS_FALLING_BEHIND_HELD_FOR;
    private static final Duration evaluationInterval = Duration.ofSeconds(10);
    private static final Duration margin = Duration.ofSeconds(20);
    private static final Duration viewsFallingBehindFires =
            lagLimit.plus(lagHeldFor).plus(export).plus(evaluationInterval).plus(margin);
    private static final Duration viewsFallingBehindResolves =
            export.multipliedBy(2).plus(evaluationInterval.multipliedBy(2)).plus(margin);

    @Autowired
    private SandboxWarehouse warehouse;

    private final Instant startedAt = Instant.now().minusSeconds(1);

    @Test
    public void dansAuthorizationIsPublishedTwiceAndAbsorbed() {
        var dansPurchase = purchaseOf(dan);

        try (var logs = new CapturedLogs(subscriptionLogger)) {
            given(scenario(workshopRuns, dansPurchase.waitingForThePayment()))
                    .when(payOnTheCheckoutPage(dansPurchase.paymentId(), card))
                    .then(
                            outcome -> assertThat(logs.messages())
                                    .anySatisfy(
                                            message -> assertThat(message)
                                                    .startsWith(
                                                            "Subscription 'payments-external' failed; it continues from its checkpoint")),
                            outcome -> {
                                var messageIds = messageIdsOf(
                                        answersAbout(dansPurchase, "payments-responses"), "PaymentAuthorized");
                                assertThat(messageIds).hasSize(2);
                                assertThat(messageIds.getFirst()).isEqualTo(messageIds.getLast());
                            },
                            outcome -> assertThat(spansOf(dansPurchase))
                                    .filteredOn(span -> span.getName().equals("forward PaymentExternalEventForwarder"))
                                    .filteredOn(span -> "PaymentAuthorized".equals(handledEventOf(span)))
                                    .hasSize(2),
                            outcome -> assertThat(commandsHandled(dansPurchase, "RecordOrderPaymentAuthorization"))
                                    .containsExactly(Map.entry("1", "3"), Map.entry("3", "3")));
        }
    }

    @Test
    public void ordersWaitInTheStoreWhileTheBrokerIsUnreachable() {
        var waitingPurchase = anotherCustomersPurchase();
        var purchaseDuringTheOutage = anotherCustomersPurchase();
        var checkpointsBefore = new AtomicReference<Map<String, Long>>();
        var shoppingCartsExternal = Map.of("eventdriven_subscription_name", "shopping-carts-external");

        var cartDuringTheOutage = scenario(
                workshopRuns,
                waitingPurchase.waitingForThePayment(),
                switchFault("broker-unreachable", true),
                purchaseDuringTheOutage.cart());

        given(cartDuringTheOutage)
                .when(purchaseDuringTheOutage.checkOut())
                .then(
                        expectResponse(ACCEPTED),
                        expectFailed("shopping-carts-external"),
                        outcome -> checkpointsBefore.set(forwarderCheckpoints()),
                        outcome -> assertThat(eventsOf(purchaseDuringTheOutage, "ShoppingCartCheckedOut"))
                                .hasSize(1),
                        grafanaApi.expectAlertRuleFiringWhenEvaluated(
                                "Views falling behind", shoppingCartsExternal, viewsFallingBehindFires),
                        outcome -> assertThat(forwarderCheckpoints())
                                .as("the forwarders' checkpoints during the outage")
                                .isEqualTo(checkpointsBefore.get()),
                        outcome -> assertThat(eventsOf(purchaseDuringTheOutage, "OrderPlaced"))
                                .isEmpty());

        try (var servletErrors = CapturedLogs.keptFromTheConsole("org.apache.catalina.core.ContainerBase")) {
            given().when(attempt(payOnTheCheckoutPage(waitingPurchase.paymentId(), card)))
                    .then(
                            expectResponse(INTERNAL_SERVER_ERROR),
                            expectFailed("shopping-carts-external"),
                            outcome -> assertThat(servletErrors.messages())
                                    .anyMatch(message -> message.contains("The message broker is unreachable")));
        }

        given().when(switchFault("broker-unreachable", false))
                .then(
                        outcome -> assertThat(eventsOf(purchaseDuringTheOutage, "OrderPlaced"))
                                .hasSize(1),
                        outcome -> assertThat(forwarderCheckpoints().get("shopping-carts-external"))
                                .isGreaterThan(checkpointsBefore.get().get("shopping-carts-external")),
                        grafanaApi.expectAlertRuleNotFiringWhenEvaluated(
                                "Views falling behind", shoppingCartsExternal, viewsFallingBehindResolves));
    }

    @Test
    public void evasReservationEndsInTheDeadLetterAndContinuesAfterReplay() {
        var evasPurchase = purchaseOf(eva);
        var reservation = new AtomicReference<Object>();

        given(scenario(workshopRuns, evasPurchase.cart()))
                .when(evasPurchase.checkOut())
                .then(
                        outcome -> reservation.set(published(outcome, ReserveStock.class)),
                        outcome -> assertThat(warehouse.requestsFor(evasPurchase.shipmentId()))
                                .filteredOn(request -> request.startsWith("stock-check:"))
                                .hasSize(3),
                        outcome -> assertThat(answersAbout(evasPurchase, "shipments-requests-dlt"))
                                .singleElement()
                                .satisfies(deadLetter -> assertThat(
                                                deadLetter.headers().lastHeader("kafka_dlt-exception-message"))
                                        .isNotNull()),
                        expectMetric(
                                "messaging.dead_lettered",
                                Map.of("messaging.destination.name", "shipments-requests"),
                                1),
                        grafanaApi.expectAlertRuleFiringWhenEvaluated("Dead letters"));

        given(payNow(evasPurchase.customerId(), evasPurchase.orderId(), evasPurchase.paymentId()))
                .when(payOnTheCheckoutPage(evasPurchase.paymentId(), card))
                .then(outcome -> assertThat(progressOf(evasPurchase)).isEqualTo("Processing"));

        given(switchFault("eva-stock-check-fails", false))
                .when(publish(reservation.get()))
                .then(outcome ->
                        assertThat(eventsOf(evasPurchase, "OrderConfirmed")).hasSize(1));
    }

    @Test
    public void finnsTooLongTrackingNumberIsDeadLetteredAndTheOrderStatusesGoOn() {
        var finnsPurchase = purchaseOf(finn);
        var laterPurchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, switchFault("finn-too-long-tracking-numbers", true), finnsPurchase.paid()))
                .when(sendPackage(finnsPurchase.orderId()))
                .then(
                        outcome -> await().atMost(Duration.ofSeconds(30))
                                .untilAsserted(
                                        () -> assertThat(deadLettersOf("order-statuses"))
                                                .anySatisfy(
                                                        deadLetter -> assertThat(deadLetter)
                                                                .containsEntry(
                                                                        "stream_id",
                                                                        finnsPurchase
                                                                                .streams()
                                                                                .get(1))
                                                                .containsEntry(
                                                                        "message_type",
                                                                        "io.eventdriven.ecommerce.orders.OrderEvent$OrderPackageSent")
                                                                .hasEntrySatisfying(
                                                                        "reason",
                                                                        reason -> assertThat((String) reason)
                                                                                .contains(
                                                                                        "value too long for type character varying(255)")))),
                        grafanaApi.expectAlertRuleFiringWhenEvaluated("Dead letters"));

        given(laterPurchase.checkedOut())
                .when(getOrderStatus(laterPurchase.customerId(), laterPurchase.orderId()))
                .then(expectResponse(OK));
    }

    private Map<String, Long> forwarderCheckpoints() {
        var checkpoints = new TreeMap<String, Long>();
        for (var row : stored(
                "select processor_id, last_processed_position from processor_checkpoints where processor_id like '%-external'"))
            checkpoints.put(
                    (String) row.get("processor_id"), ((Number) row.get("last_processed_position")).longValue());
        return checkpoints;
    }

    private Map<String, Object> firstEventAfterTheCheckpointOf(String subscription) {
        return stored("""
                        select m.stream_id, m.message_type
                        from messages m, processor_checkpoints c
                        where c.processor_id = ?
                          and (m.transaction_id, m.global_position)
                              > (c.last_processed_transaction_id::text::xid8, c.last_processed_position)
                        order by m.transaction_id, m.global_position
                        limit 1
                        """, subscription).getFirst();
    }

    private String progressOf(Purchase purchase) {
        return String.valueOf(stored(
                        "select progress from order_status where order_id_value = ?",
                        purchase.orderId().value())
                .getFirst()
                .get("progress"));
    }

    private List<ConsumerRecord<String, byte[]>> answersAbout(Purchase purchase, String topic) {
        return KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), topic).stream()
                .filter(record -> record.timestamp() >= startedAt.toEpochMilli())
                .filter(record -> new String(record.value(), StandardCharsets.UTF_8)
                        .contains(purchase.orderId().value()))
                .toList();
    }

    private static List<String> messageIdsOf(List<ConsumerRecord<String, byte[]>> records, String type) {
        return records.stream()
                .filter(record -> new String(
                                record.headers().lastHeader("__TypeId__").value(), StandardCharsets.UTF_8)
                        .endsWith(type))
                .map(record ->
                        new String(record.headers().lastHeader("messageId").value(), StandardCharsets.UTF_8))
                .toList();
    }

    private String handledEventOf(SpanData span) {
        return spans.getFinishedSpanItems().stream()
                .filter(parent -> parent.getSpanId().equals(span.getParentSpanId()))
                .map(parent -> parent.getName().replace("handle ", ""))
                .findFirst()
                .orElse("");
    }
}
