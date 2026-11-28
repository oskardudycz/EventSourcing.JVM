package io.eventdriven.ecommerce;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;

import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPlaced;
import io.eventdriven.ecommerce.orders.OrderFacade;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.FailingSubscriptions;
import io.eventdriven.testing.eventstore.FailingSubscriptionsConfiguration;
import io.eventdriven.testing.grafana.GrafanaApi;
import io.eventdriven.testing.tracing.InMemorySpansConfiguration;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A subscription of the PostgreSQL event store stuck on one event, as Grafana LGTM shows it. The metrics go out every 5
 * seconds, as the application sends them, so each export carries the highest lag of the attempts since the last one.
 */
@DirtiesContext
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eventstore.type=postgresql"})
@AutoConfigureTracing
@AutoConfigureMetrics
@ActiveProfiles("in-memory")
@Import({OutsideWorld.class, InMemorySpansConfiguration.class, FailingSubscriptionsConfiguration.class})
public class StuckSubscriptionTests extends ApiE2ESpecification {
    private static final TestDatabases.Grafana grafana = TestDatabases.grafana();
    private static final GrafanaApi grafanaApi = new GrafanaApi(grafana);
    private static final Duration export = Duration.ofSeconds(5);
    private static final Duration lagLimit = Duration.ofSeconds(5);
    private static final Duration lagHeldFor = Duration.ofMinutes(1);
    private static final Duration evaluationInterval = Duration.ofSeconds(10);
    private static final Duration margin = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("management.otlp.metrics.export.enabled", () -> "true");
        registry.add("management.otlp.metrics.export.url", () -> grafana.otlpHttpUrl() + "/v1/metrics");
        registry.add("management.otlp.metrics.export.step", export::toString);
        TestDatabases.addPostgreSQLEventStore(registry, TestDatabases.newPostgreSQLDatabase());
    }

    @Autowired
    private FailingSubscriptions failingSubscriptions;

    private final UUID customerId = UUID.randomUUID();
    private final Order.Id orderId =
            Order.Id.derivedFrom(ShoppingCart.Id.of(customerId, 1).value());
    private final Map<String, String> orderStatuses = Map.of("eventdriven_subscription_name", "order-statuses");

    @Test
    public void aStuckSubscriptionFiresViewsFallingBehindNamingIt() {
        given(
                        failingSubscriptions.failEveryTimeAfterHandling(
                                "order-statuses", OrderFacade.mapToStreamId(orderId), OrderPlaced.class),
                        addProductItem(customerId, UUID.randomUUID(), 2))
                .when(withoutCatchingUp(checkOut(customerId, weakETag(0))))
                .then(
                        grafanaApi.expectAlertFiring(
                                "Views falling behind",
                                orderStatuses,
                                lagLimit.plus(lagHeldFor)
                                        .plus(export)
                                        .plus(evaluationInterval)
                                        .plus(margin)),
                        grafanaApi.expectEachQueryShowing("eventdriven-internals", "Subscription lag"),
                        grafanaApi.expectEachQueryShowing("purchases", "Subscription lag"));

        given().when(failingSubscriptions.stopFailing())
                .then(grafanaApi.expectAlertResolved(
                        "Views falling behind",
                        orderStatuses,
                        export.multipliedBy(2)
                                .plus(evaluationInterval.multipliedBy(2))
                                .plus(margin)));
    }
}
