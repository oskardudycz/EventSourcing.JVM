package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

public abstract class IntegrationScenarioTests extends ScenarioSpecification {
    private final TestStep workshopRuns = theWorkshopRuns("integration");

    private static final List<String> channels = List.of(
            "shopping_carts-external",
            "orders-internal",
            "payments-requests",
            "payments-responses",
            "payments-internal",
            "shipments-requests",
            "shipments-responses",
            "shipments-internal");

    @Test
    public void aPurchasesPrivateEventsStayInTheStoreAndItsPublicEventsGoToTheOrdersQueueByTheOrdersRoutingKey() {
        var purchase = anotherCustomersPurchase();
        var orderId = purchase.orderId().value();

        given(scenario(workshopRuns, purchase.paid()))
                .when(sendPackage(purchase.orderId()))
                .then(
                        outcome -> assertThat(eventsOf(purchase))
                                .extracting(ScenarioSpecification::typeOf)
                                .contains("PaymentAuthorizationRequested", "PaymentAuthorized", "PaymentCaptured"),
                        outcome -> assertThat(recordsOf("payments-responses", orderId))
                                .extracting(record -> KafkaTopics.header(record, "__TypeId__"))
                                .containsExactlyInAnyOrder(
                                        "io.eventdriven.ecommerce.payments.external.PaymentExternalEvent$PaymentAuthorized",
                                        "io.eventdriven.ecommerce.payments.external.PaymentExternalEvent$PaymentCaptured"),
                        outcome -> assertThat(recordsOf("payments-responses", orderId))
                                .allSatisfy(record -> assertThat(record.key()).isEqualTo(Urns.routingKeyOf(orderId))),
                        outcome -> assertThat(recordsOf("orders-payments-responses", orderId))
                                .hasSize(2),
                        outcome -> {
                            for (var channel : channels)
                                assertThat(KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), channel))
                                        .as("types published on %s", channel)
                                        .extracting(record -> KafkaTopics.header(record, "__TypeId__"))
                                        .noneMatch(type -> type.contains("Event$") && !type.contains(".external."));
                        });
    }

    private static List<ConsumerRecord<String, byte[]>> recordsOf(String topic, String orderId) {
        return KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), topic).stream()
                .filter(record -> new String(record.value(), StandardCharsets.UTF_8).contains(orderId))
                .toList();
    }
}
