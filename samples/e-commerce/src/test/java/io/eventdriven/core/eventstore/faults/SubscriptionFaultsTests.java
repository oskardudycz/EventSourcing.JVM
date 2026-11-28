package io.eventdriven.core.eventstore.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariDataSource;
import io.eventdriven.core.eventstore.Checkpoint;
import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.EventStore.AppendResult;
import io.eventdriven.core.eventstore.Subscription;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailEveryWrite;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailOnceAfterHandling;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.SlowWrite;
import io.eventdriven.core.eventstore.postgresql.PostgreSQLEventStore;
import io.eventdriven.core.eventstore.postgresql.PostgreSQLTestDatabase;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.processing.RetryBackOff;
import io.eventdriven.core.projections.CounterEvent;
import io.eventdriven.core.projections.CounterId;
import io.eventdriven.core.projections.CounterProjection;
import io.eventdriven.core.projections.CounterRepository;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.testing.messaging.TestMessages;
import io.eventdriven.testing.projections.ProjectionsDatabase;
import io.eventdriven.testing.tracing.TestTracing;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class SubscriptionFaultsTests {
    private final TestTracing tracing = new TestTracing();
    private final SubscriptionCheckpoints checkpoints =
            ProjectionsDatabase.POSTGRESQL.bean(SubscriptionCheckpoints.class);
    private final CounterRepository counters = ProjectionsDatabase.POSTGRESQL.bean(CounterRepository.class);
    private final HikariDataSource dataSource = PostgreSQLTestDatabase.dataSource();
    private final PostgreSQLEventStore postgreSQL = new PostgreSQLEventStore(
            dataSource,
            tracing.messageContext(),
            TestMessages.serializerTrustingPackageOf(CounterEvent.class),
            checkpoints,
            RetryBackOff.exponential(Duration.ofMillis(100)),
            Duration.ofMillis(50));
    private final SubscriptionFaults faults = new SubscriptionFaults();
    private final EventStore store = new FaultyEventStore(postgreSQL, faults, tracing.messageContext());
    private final String subscription = "test-%s".formatted(UUID.randomUUID());
    private final String customer = UUID.randomUUID().toString();
    private final String otherCustomer = UUID.randomUUID().toString();
    private final CounterId customersCounter = new CounterId(UUID.randomUUID().toString());
    private final CounterId otherCustomersCounter =
            new CounterId(UUID.randomUUID().toString());
    private final Map<CounterId, AtomicInteger> deliveries = new ConcurrentHashMap<>();

    @AfterEach
    void closeTheStore() {
        postgreSQL.close();
        dataSource.close();
    }

    @Test
    public void failingOnceAfterTheHandlerRollsTheProjectionBackAndDeliversTheEventAgainForTheMatchedCustomerOnly() {
        faults.switchOn(new FailOnceAfterHandling(EventMatch.of(subscription, CounterEvent.Started.class, customer)));
        subscribeTheCounters();

        startCounterAs(customer, customersCounter);
        startCounterAs(otherCustomer, otherCustomersCounter);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(counters.findById(customersCounter)).isPresent());
        assertThat(deliveriesOf(customersCounter)).isEqualTo(2);
        assertThat(deliveriesOf(otherCustomersCounter)).isEqualTo(1);
        assertThat(counters.findById(otherCustomersCounter)).isPresent();
    }

    @Test
    public void failingEveryWriteKeepsTheCheckpointBeforeTheEventAndSwitchingItOffLetsTheSubscriptionCatchUp() {
        var failing = new FailEveryWrite(EventMatch.of(subscription, CounterEvent.Started.class, customer));
        faults.switchOn(failing);
        subscribeTheCounters();

        var stuckOn = startCounterAs(customer, customersCounter);
        startCounterAs(otherCustomer, otherCustomersCounter);

        await().atMost(Duration.ofSeconds(10)).until(() -> deliveriesOf(customersCounter) >= 3);
        assertThat(deliveriesOf(otherCustomersCounter)).isZero();
        assertThat(checkpoints.lastProcessed(subscription).filter(checkpoint -> checkpoint.compareTo(stuckOn) >= 0))
                .as("A checkpoint at or past the event the subscription is stuck on")
                .isEmpty();

        faults.switchOff(failing);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() ->
                        assertThat(counters.findById(otherCustomersCounter)).isPresent());
        assertThat(counters.findById(customersCounter)).isPresent();
    }

    @Test
    public void slowingTheWriteDelaysOnlyTheMatchedEventsByTheSetTime() {
        var slowdown = Duration.ofSeconds(1);
        faults.switchOn(new SlowWrite(EventMatch.of(subscription, CounterEvent.Started.class, customer), slowdown));
        var subscribed = subscribeTheCounters();

        var otherCustomersWrite = timeToProcess(subscribed, startCounterAs(otherCustomer, otherCustomersCounter));
        var customersWrite = timeToProcess(subscribed, startCounterAs(customer, customersCounter));

        assertThat(otherCustomersWrite).isLessThan(slowdown);
        assertThat(customersWrite).isGreaterThanOrEqualTo(slowdown);
    }

    @Test
    public void aFaultInEverySubscriptionHitsEachSubscriptionThatHandlesTheEvent() {
        var otherSubscription = "test-%s".formatted(UUID.randomUUID());
        faults.switchOn(
                new FailOnceAfterHandling(EventMatch.inEverySubscription(CounterEvent.Started.class, customer)));
        subscribeTheCounters();
        store.subscribe(otherSubscription, List.of(CounterEvent.Started.class), envelope -> {});

        startCounterAs(customer, customersCounter);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(faults.subscriptionsHandling(CounterEvent.Started.class))
                        .contains(subscription, otherSubscription)
                        .allSatisfy(name -> assertThat(faults.deliveriesOf(
                                        name, streamOf(customersCounter), CounterEvent.Started.class))
                                .isEqualTo(2)));
    }

    private Subscription subscribeTheCounters() {
        var projection = new CounterProjection(counters);

        return store.subscribe(subscription, projection.canHandle(), envelope -> {
            var counterId = counterOf(envelope);
            if (!counterId.equals(customersCounter) && !counterId.equals(otherCustomersCounter)) return;

            deliveries.computeIfAbsent(counterId, _ -> new AtomicInteger()).incrementAndGet();
            projection.handle(envelope);
        });
    }

    private Checkpoint startCounterAs(String customerId, CounterId counterId) {
        try (var _ = tracing.messageContext().forCustomer(customerId)) {
            return ((AppendResult.Success) store.append(streamOf(counterId), new CounterEvent.Started(counterId)))
                    .lastEvent();
        }
    }

    private static Duration timeToProcess(Subscription subscription, Checkpoint event) {
        var start = System.nanoTime();
        subscription.whenProcessed(event);

        return Duration.ofNanos(System.nanoTime() - start);
    }

    private int deliveriesOf(CounterId counterId) {
        var delivered = deliveries.get(counterId);

        return delivered == null ? 0 : delivered.get();
    }

    private static CounterId counterOf(MessageEnvelope<Object> envelope) {
        return switch (envelope.message()) {
            case CounterEvent.Started started -> started.counterId();
            case CounterEvent.Incremented incremented -> incremented.counterId();
            case CounterEvent.Paused paused -> paused.counterId();
            case CounterEvent.Finished finished -> finished.counterId();
            default -> throw new IllegalArgumentException("Not a counter event: " + envelope.message());
        };
    }

    private static String streamOf(CounterId counterId) {
        return "Counter-%s".formatted(counterId.value());
    }
}
