package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

public abstract class ObservabilityScenarioTests extends ScenarioSpecification {
    private final TestStep workshopRuns = theWorkshopRuns("observability");

    private static final Scenario.NamedCustomer ben =
            Scenarios.named("observability").customer("Ben").orElseThrow();
    private static final String ordersPaymentsResponses = "orders-payments-responses process";
    private static final List<String> checkOutEvents =
            List.of("ShoppingCartCheckedOut", "OrderPlaced", "PaymentAuthorizationRequested", "StockReserved");

    private static final List<String> flowStarts = List.of("ShoppingCartCheckedOut", "CheckoutSessionCreated");
    private static final Map<String, String> causedByTheHandlingOf = Map.ofEntries(
            Map.entry("OrderPlaced", "PlaceOrder"),
            Map.entry("PaymentAuthorizationRequested", "AuthorizePayment"),
            Map.entry("StockReserved", "ReserveStock"),
            Map.entry("OrderStockReserved", "RecordOrderStockReservation"),
            Map.entry("PaymentAuthorized", "ConfirmPaymentAuthorization"),
            Map.entry("OrderPaymentAuthorized", "RecordOrderPaymentAuthorization"),
            Map.entry("OrderConfirmed", "RecordOrderPaymentAuthorization"),
            Map.entry("FulfillmentRequested", "RequestFulfillment"),
            Map.entry("PackageWasSent", "ConfirmPackageSent"),
            Map.entry("OrderPackageSent", "RecordOrderPackageSent"),
            Map.entry("OrderPaymentDue", "RecordOrderPackageSent"),
            Map.entry("PaymentCaptureRequested", "CapturePayment"),
            Map.entry("PaymentCaptured", "ConfirmPaymentCapture"),
            Map.entry("OrderPaymentCaptured", "RecordOrderPaymentCapture"),
            Map.entry("OrderCompleted", "RecordOrderPaymentCapture"));

    @Test
    public void aPurchaseHasTwoCorrelationIdsAndAChainOfCausation() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.paid()))
                .when(sendPackage(purchase.orderId()))
                .then(outcome -> {
                    var events = eventsOf(purchase).stream()
                            .filter(event -> !typeOf(event).equals("ProductItemAddedToShoppingCart"))
                            .toList();
                    var checkOut = correlationIdOf(events, "ShoppingCartCheckedOut");
                    var payNow = correlationIdOf(events, "CheckoutSessionCreated");
                    var handlings = spans.getFinishedSpanItems().stream()
                            .filter(span -> attribute(span, "messaging.message.id") != null)
                            .toList();

                    assertThat(events.stream()
                                    .map(event -> event.get("correlation_id"))
                                    .distinct())
                            .as("correlation ids of %s", events)
                            .containsExactlyInAnyOrder(checkOut, payNow);
                    assertThat(events)
                            .filteredOn(event -> checkOutEvents.contains(typeOf(event)))
                            .hasSize(checkOutEvents.size())
                            .allSatisfy(event -> assertThat(event.get("correlation_id"))
                                    .as("correlation id of %s", typeOf(event))
                                    .isEqualTo(checkOut));
                    assertThat(correlationIdOf(events, "PaymentAuthorized")).isEqualTo(payNow);
                    assertThat(events)
                            .filteredOn(event -> flowStarts.contains(typeOf(event)))
                            .hasSize(flowStarts.size())
                            .allSatisfy(event -> assertThat(event.get("causation_id"))
                                    .as("causation id of %s, which starts its flow", typeOf(event))
                                    .isEqualTo(event.get("correlation_id")));
                    assertThat(causesOf(events, handlings))
                            .as("the message whose handling caused each event")
                            .containsExactlyInAnyOrderEntriesOf(causedByTheHandlingOf);
                });
    }

    @Test
    public void theOuterConfirmationSpanCarriesAThirdId() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.waitingForThePayment()))
                .when(payOnTheCheckoutPage(purchase.paymentId(), card))
                .then(outcome -> {
                    var events = eventsOf(purchase);
                    var payNow = correlationIdOf(events, "CheckoutSessionCreated");
                    var confirmation = events.stream()
                            .filter(event -> typeOf(event).equals("PaymentAuthorized"))
                            .map(event -> event.get("causation_id"))
                            .findFirst()
                            .orElseThrow();
                    var confirmations = spans.getFinishedSpanItems().stream()
                            .filter(span -> span.getName().equals("handle ConfirmPaymentAuthorization"))
                            .filter(span -> confirmation.equals(attribute(span, "messaging.message.id")))
                            .collect(Collectors.toMap(
                                    span -> isNested(span) ? "nested" : "outer",
                                    span -> attribute(span, "messaging.message.correlation_id")));

                    assertThat(confirmations).containsOnlyKeys("outer", "nested");
                    assertThat(confirmations.get("nested")).isEqualTo(payNow);
                    assertThat(confirmations.get("outer"))
                            .isNotIn(events.stream()
                                    .map(event -> event.get("correlation_id"))
                                    .toList());
                });
    }

    @Test
    public void bensPurchaseHasTwoMoreTraces() {
        var bensPurchase = purchaseOf(ben);
        var anotherPurchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, anotherPurchase.completed(), bensPurchase.paid()))
                .when(sendPackage(bensPurchase.orderId()))
                .then(outcome -> {
                    var bensTraces = tracesOf(bensPurchase);
                    var otherTraces = tracesOf(anotherPurchase);

                    assertThat(bensTraces)
                            .as("Ben's traces, against another purchase's %s", otherTraces)
                            .hasSize(otherTraces.size() + 2);
                    assertThat(startingAtTheOrdersPaymentsResponsesQueue(bensTraces))
                            .containsExactlyInAnyOrder("handle PaymentAuthorized", "handle PaymentCaptured");
                    assertThat(startingAtTheOrdersPaymentsResponsesQueue(otherTraces))
                            .isEmpty();
                });
    }

    @Test
    public void anotherCustomersPurchaseHasATraceForCheckOutAndOneForPayNow() {
        var purchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, purchase.paid()))
                .when(sendPackage(purchase.orderId()))
                .then(
                        outcome -> assertThat(tracesOf(purchase).values())
                                .filteredOn(root -> !root.equals(
                                                "http post /customers/{customerId}/shopping-carts/current/product-items")
                                        && !root.startsWith("http post /sandbox/warehouse"))
                                .containsExactlyInAnyOrder(
                                        "http post /customers/{customerId}/shopping-carts/current/checkout",
                                        "http post /customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session"));
    }

    @Test
    public void bensPaymentsResponsesMessageHasNoTraceparentButKeepsItsIds() {
        var bensPurchase = purchaseOf(ben);
        var anotherPurchase = anotherCustomersPurchase();

        given(scenario(workshopRuns, anotherPurchase.paid(), bensPurchase.waitingForThePayment()))
                .when(payOnTheCheckoutPage(bensPurchase.paymentId(), card))
                .then(outcome -> {
                    var answers = KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), "payments-responses");

                    assertThat(answersAbout(answers, bensPurchase)).isNotEmpty().allSatisfy(answer -> {
                        assertThat(answer.headers().lastHeader("traceparent")).isNull();
                        assertThat(new String(
                                        answer.headers().lastHeader("baggage").value(), StandardCharsets.UTF_8))
                                .contains("correlationId=", "causationId=", "customerId=" + ben.id());
                        assertThat(answer.headers().lastHeader("messageId")).isNotNull();
                    });
                    assertThat(answersAbout(answers, anotherPurchase))
                            .isNotEmpty()
                            .allSatisfy(answer -> assertThat(answer.headers().lastHeader("traceparent"))
                                    .isNotNull());

                    var events = eventsOf(bensPurchase);
                    assertThat(correlationIdOf(events, "OrderPaymentAuthorized"))
                            .as("the order's event keeps the correlation id of the payment's")
                            .isEqualTo(correlationIdOf(events, "PaymentAuthorized"));
                });
    }

    private Map<String, String> tracesOf(Purchase purchase) {
        var spanIds =
                spans.getFinishedSpanItems().stream().map(SpanData::getSpanId).collect(Collectors.toSet());
        var roots = spans.getFinishedSpanItems().stream()
                .filter(span -> !spanIds.contains(span.getParentSpanId()))
                .collect(Collectors.toMap(SpanData::getTraceId, SpanData::getName, (first, second) -> first));

        return spansOf(purchase).stream()
                .map(SpanData::getTraceId)
                .distinct()
                .collect(Collectors.toMap(traceId -> traceId, traceId -> roots.getOrDefault(traceId, "")));
    }

    private List<String> startingAtTheOrdersPaymentsResponsesQueue(Map<String, String> traces) {
        var all = spans.getFinishedSpanItems();
        var names = all.stream()
                .collect(Collectors.toMap(SpanData::getSpanId, SpanData::getName, (first, second) -> first));

        return all.stream()
                .filter(span -> ordersPaymentsResponses.equals(traces.get(span.getTraceId())))
                .filter(span -> ordersPaymentsResponses.equals(names.get(span.getParentSpanId())))
                .map(SpanData::getName)
                .toList();
    }

    private boolean isNested(SpanData span) {
        return spans.getFinishedSpanItems().stream()
                .anyMatch(parent -> parent.getSpanId().equals(span.getParentSpanId())
                        && parent.getName().equals("command.handle"));
    }

    private static List<ConsumerRecord<String, byte[]>> answersAbout(
            List<ConsumerRecord<String, byte[]>> answers, Purchase purchase) {
        return answers.stream()
                .filter(answer -> new String(answer.value(), StandardCharsets.UTF_8)
                        .contains(purchase.paymentId().value()))
                .toList();
    }

    private static Map<String, String> causesOf(List<Map<String, Object>> events, List<SpanData> handlings) {
        var causes = new TreeMap<String, String>();
        for (var event : events) {
            if (flowStarts.contains(typeOf(event))) continue;

            causes.put(
                    typeOf(event),
                    handlings.stream()
                            .filter(handling -> String.valueOf(event.get("causation_id"))
                                            .equals(attribute(handling, "messaging.message.id"))
                                    && String.valueOf(event.get("correlation_id"))
                                            .equals(attribute(handling, "messaging.message.correlation_id")))
                            .map(handling -> handling.getName().replace("handle ", ""))
                            .distinct()
                            .collect(Collectors.joining(", ")));
        }
        return causes;
    }
}
