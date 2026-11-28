package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.orders.OrderFacade;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentFacade;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentFacade;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartFacade;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import io.eventdriven.testing.tracing.InMemorySpansConfiguration;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "messaging.bus=kafka",
            "eventstore.type=postgresql",
            "projections.database=postgresql",
            "management.otlp.metrics.export.enabled=true",
            "management.otlp.metrics.export.step=5s"
        })
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({OutsideWorld.class, InMemorySpansConfiguration.class, RecordedEventsConfiguration.class})
public abstract class ScenarioSpecification extends ApiE2ESpecification {
    protected static final String card = "4242 4242 4242 4242";
    protected static final TestDatabases.Grafana grafana = TestDatabases.grafana();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        var database = TestDatabases.newPostgreSQLDatabase();

        registry.add("spring.kafka.bootstrap-servers", TestDatabases::kafkaBootstrapServers);
        registry.add("management.otlp.metrics.export.url", () -> grafana.otlpHttpUrl() + "/v1/metrics");
        TestDatabases.addProjectionsDatabase(registry, database);
        TestDatabases.addPostgreSQLEventStore(registry, database);
    }

    @Value("${eventstore.postgresql.url}")
    private String databaseUrl;

    public record Purchase(UUID customerId) {
        public ShoppingCart.Id cartId() {
            return ShoppingCart.Id.of(customerId, 1);
        }

        public Order.Id orderId() {
            return Order.Id.derivedFrom(cartId().value());
        }

        public Payment.Id paymentId() {
            return Payment.Id.derivedFrom(orderId().value());
        }

        public Payment.Id retriedPaymentId() {
            return Payment.Id.derivedFrom(orderId().value(), 2);
        }

        public Shipment.Id shipmentId() {
            return Shipment.Id.derivedFrom(orderId().value());
        }

        public List<String> streams() {
            return List.of(
                    ShoppingCartFacade.mapToStreamId(cartId()),
                    OrderFacade.mapToStreamId(orderId()),
                    PaymentFacade.mapToStreamId(paymentId()),
                    ShipmentFacade.mapToStreamId(shipmentId()));
        }

        public TestStep[] cartWithTwoProducts() {
            return new TestStep[] {
                addProductItem(customerId, UUID.randomUUID(), 1), addProductItem(customerId, UUID.randomUUID(), 2)
            };
        }

        public TestRequest checkOut() {
            return ShoppingCartRequests.checkOut(customerId, weakETag(1));
        }

        public TestStep[] checkedOut() {
            return scenario(cartWithTwoProducts(), checkOut());
        }

        public TestStep[] waitingForThePayment() {
            return scenario(checkedOut(), payNow(customerId, orderId(), paymentId()));
        }

        public TestStep[] paid() {
            return scenario(waitingForThePayment(), payOnTheCheckoutPage(paymentId(), card));
        }

        public TestStep[] completed() {
            return scenario(paid(), sendPackage(orderId()));
        }
    }

    protected static TestStep[] withoutCatchingUp(TestStep[] steps) {
        return Arrays.stream(steps).map(ApiE2ESpecification::withoutCatchingUp).toArray(TestStep[]::new);
    }

    protected static Purchase purchaseOf(Scenario.NamedCustomer customer) {
        return new Purchase(customer.id());
    }

    protected static Purchase anotherCustomersPurchase() {
        return new Purchase(UUID.randomUUID());
    }

    protected List<SpanData> spansOf(Purchase purchase) {
        assertThat(spans).as("Reading spans needs the in-memory spans").isNotNull();

        return spans.getFinishedSpanItems().stream()
                .filter(span -> purchase.customerId().toString().equals(attribute(span, "customerId")))
                .toList();
    }

    protected static @Nullable String attribute(SpanData span, String name) {
        return span.getAttributes().asMap().entrySet().stream()
                .filter(attribute -> attribute.getKey().getKey().equals(name))
                .map(attribute -> String.valueOf(attribute.getValue()))
                .findFirst()
                .orElse(null);
    }

    protected List<Map<String, Object>> stored(String sql, Object... parameters) {
        var server = TestDatabases.postgreSQL();
        try (var connection = DriverManager.getConnection(databaseUrl, server.username(), server.password());
                var statement = connection.prepareStatement(sql)) {
            for (var i = 0; i < parameters.length; i++) statement.setObject(i + 1, parameters[i]);

            var rows = new ArrayList<Map<String, Object>>();
            try (var result = statement.executeQuery()) {
                var columns = result.getMetaData();
                while (result.next()) {
                    var row = new LinkedHashMap<String, Object>();
                    for (var column = 1; column <= columns.getColumnCount(); column++)
                        row.put(columns.getColumnLabel(column), result.getObject(column));
                    rows.add(row);
                }
            }
            return rows;
        } catch (SQLException e) {
            throw new IllegalStateException("Reading the store failed: " + sql, e);
        }
    }

    protected List<Map<String, Object>> eventsOf(Purchase purchase) {
        return stored("""
                select stream_id, stream_position, message_type, message_id,
                       message_metadata->>'correlationId' as correlation_id,
                       message_metadata->>'causationId' as causation_id
                from messages
                where stream_id = any(?)
                order by global_position
                """, (Object) purchase.streams().toArray(String[]::new));
    }

    protected List<Map<String, Object>> eventsOf(Purchase purchase, String type) {
        return eventsOf(purchase).stream()
                .filter(event -> typeOf(event).equals(type))
                .toList();
    }

    protected static String typeOf(Map<String, Object> event) {
        var type = (String) event.get("message_type");
        return type.substring(type.lastIndexOf('$') + 1);
    }

    protected static Object correlationIdOf(List<Map<String, Object>> events, String type) {
        return events.stream()
                .filter(event -> typeOf(event).equals(type))
                .map(event -> event.get("correlation_id"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No %s in %s".formatted(type, events)));
    }

    protected List<Map.Entry<String, String>> commandsHandled(Purchase purchase, String commandType) {
        var orderStream = OrderFacade.mapToStreamId(purchase.orderId());

        return spans.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals("command.handle"))
                .filter(span -> commandType.equals(attribute(span, "eventdriven.command.type")))
                .filter(span -> orderStream.equals(attribute(span, "eventdriven.stream.name")))
                .sorted(Comparator.comparing(SpanData::getStartEpochNanos))
                .map(span -> Map.entry(
                        String.valueOf(attribute(span, "eventdriven.stream.version.before")),
                        String.valueOf(attribute(span, "eventdriven.stream.version.after"))))
                .toList();
    }

    protected static Object published(Outcome outcome, Class<?> type) {
        return outcome.published().stream()
                .map(MessageEnvelope::message)
                .filter(type::isInstance)
                .findFirst()
                .orElseThrow(() -> new AssertionError("No %s published".formatted(type.getSimpleName())));
    }
}
