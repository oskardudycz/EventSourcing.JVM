package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.OK;

import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "workshop.scenario=tools")
public class ToolsScenarioTests extends ScenarioSpecification {
    private static final List<String> channels = List.of(
            "orders-internal", "payments-requests", "payments-responses", "shipments-requests", "shipments-responses");

    @Test
    public void aPurchaseShowsInEveryStore() {
        var purchase = anotherCustomersPurchase();

        given(purchase.paid())
                .when(sendPackage(purchase.orderId()))
                .then(
                        expectMetric(
                                "eventdriven.event.appending.count",
                                Map.of("eventdriven.event.type", "OrderCompleted"),
                                1),
                        outcome -> assertThat(spansOf(purchase))
                                .anySatisfy(span -> assertThat(attribute(span, "eventdriven.stream.name"))
                                        .isEqualTo(purchase.streams().get(1))),
                        outcome -> assertThat(eventsOf(purchase))
                                .extracting(event -> event.get("stream_id"))
                                .containsAll(purchase.streams()),
                        outcome -> {
                            for (var view : List.of("order_status", "customer_order"))
                                assertThat(stored(
                                                "select order_id_value from %s where order_id_value = ?"
                                                        .formatted(view),
                                                purchase.orderId().value()))
                                        .as("the order in the view %s", view)
                                        .hasSize(1);
                        },
                        outcome -> assertThat(stored("select processor_id from processor_checkpoints"))
                                .extracting(row -> row.get("processor_id"))
                                .contains("order-statuses", "payments-external", "shipments-external"),
                        outcome -> {
                            for (var channel : channels)
                                assertThat(KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), channel))
                                        .as("messages of the purchase on %s", channel)
                                        .anySatisfy(record -> assertThat(
                                                        new String(record.value(), StandardCharsets.UTF_8))
                                                .contains(purchase.orderId().value()));
                        });

        given().when(getOrderStatus(purchase.customerId(), purchase.orderId()))
                .then(expectResponse(OK, satisfying(response -> {
                    assertThat(response.json().path("progress").asString()).isEqualTo("Completed");
                    assertThat(response.json().path("carrier").asString()).isEqualTo("Sandbox Express");
                })));
    }
}
