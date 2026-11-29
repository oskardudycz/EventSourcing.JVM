package io.eventdriven.ecommerce;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailEveryWrite;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPlaced;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification;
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

@DirtiesContext
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eventstore.type=postgresql"})
@AutoConfigureTracing
@AutoConfigureMetrics
@ActiveProfiles("in-memory")
@Import({OutsideWorld.class, InMemorySpansConfiguration.class})
public class StuckSubscriptionTests extends ApiE2ESpecification {
    private static final TestDatabases.Grafana grafana = TestDatabases.grafana();
    private static final GrafanaApi grafanaApi = new GrafanaApi(grafana);
    private static final Duration export = Duration.ofSeconds(1);
    private static final Duration lagLimit = TestDatabases.VIEWS_FALLING_BEHIND_LAG_LIMIT;
    private static final Duration lagHeldFor = TestDatabases.VIEWS_FALLING_BEHIND_HELD_FOR;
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
    private SubscriptionFaults subscriptionFaults;

    private final UUID customerId = UUID.randomUUID();
    private final Map<String, String> orderStatuses = Map.of("eventdriven_subscription_name", "order-statuses");

    @Test
    public void aStuckSubscriptionFiresViewsFallingBehindNamingIt() {
        given(theOrderStatusesFailToWriteThePlacedOrder(true), addProductItem(customerId, UUID.randomUUID(), 2))
                .when(checkOut(customerId, weakETag(0)))
                .then(
                        expectFailed("order-statuses"),
                        grafanaApi.expectMetricInPrometheus(
                                "eventdriven_subscription_failed{eventdriven_subscription_name=\"order-statuses\"}"),
                        grafanaApi.expectAlertFiring(
                                "Views falling behind",
                                orderStatuses,
                                lagLimit.plus(lagHeldFor)
                                        .plus(export)
                                        .plus(evaluationInterval)
                                        .plus(margin)),
                        grafanaApi.expectEachQueryShowing("eventdriven-internals", "Subscription lag"),
                        grafanaApi.expectEachQueryShowing("purchases", "Subscription lag"));

        given().when(theOrderStatusesFailToWriteThePlacedOrder(false))
                .then(grafanaApi.expectAlertRuleNotFiringWhenEvaluated(
                        "Views falling behind",
                        orderStatuses,
                        export.multipliedBy(2)
                                .plus(evaluationInterval.multipliedBy(2))
                                .plus(margin)));
    }

    private TestStep theOrderStatusesFailToWriteThePlacedOrder(boolean failing) {
        var failingWrite =
                new FailEveryWrite(EventMatch.of("order-statuses", OrderPlaced.class, customerId.toString()));

        return (TestAction) () -> {
            if (failing) subscriptionFaults.switchOn(failingWrite);
            else subscriptionFaults.switchOff(failingWrite);
        };
    }
}
