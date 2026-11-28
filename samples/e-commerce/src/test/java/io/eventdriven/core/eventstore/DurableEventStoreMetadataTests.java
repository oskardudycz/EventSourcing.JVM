package io.eventdriven.core.eventstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.testing.projections.ProjectionsDatabase;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Metadata tests of the stores that keep checkpoints and deliver a failed event again on their own. */
public abstract class DurableEventStoreMetadataTests extends EventStoreMetadataTests {
    private final String name = "stuck-" + UUID.randomUUID();
    private final AtomicBoolean failing = new AtomicBoolean(true);

    @Test
    public void aStuckSubscriptionRecordsAGrowingLagOnEveryAttempt() {
        subscribeFromNow();

        eventStore().append(streamId, new Stuck("cart"));

        var lagAfterEachAttempt = new ArrayList<Duration>();
        var attempts = new AtomicLong();
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(10))
                .until(() -> {
                    var lag = lag();
                    if (lag.count() > attempts.get()) {
                        attempts.set(lag.count());
                        lagAfterEachAttempt.add(Duration.ofNanos((long) lag.max(TimeUnit.NANOSECONDS)));
                    }
                    return lagAfterEachAttempt.size() >= 3;
                });
        assertThat(lagAfterEachAttempt).isSorted().doesNotHaveDuplicates();
    }

    @Test
    public void aSubscriptionThatRecoversRecordsALowLagForNewEvents() {
        var subscription = subscribeFromNow();
        var stuck = eventStore().append(streamId, new Stuck("cart"));
        await().atMost(Duration.ofSeconds(10))
                .until(() ->
                        lag().max(TimeUnit.MILLISECONDS) > Duration.ofSeconds(1).toMillis());

        failing.set(false);
        subscription.whenProcessed(lastEventOf(stuck));
        var countBefore = lag().count();
        var totalBefore = lag().totalTime(TimeUnit.MILLISECONDS);
        var later = eventStore().append(otherStreamId, new Stuck("later"));
        subscription.whenProcessed(lastEventOf(later));

        assertThat(lag().count()).isEqualTo(countBefore + 1);
        assertThat(lag().totalTime(TimeUnit.MILLISECONDS) - totalBefore).isLessThan(500);
    }

    private Subscription subscribeFromNow() {
        var now = eventStore().append("Marker-%s".formatted(UUID.randomUUID()), new Added("marker", name));
        var checkpoint = lastEventOf(now);
        ProjectionsDatabase.H2
                .bean(SubscriptionCheckpoints.class)
                .handle(name, checkpoint.transactionId(), checkpoint.position(), () -> {});

        return eventStore().subscribe(name, List.of(Stuck.class), envelope -> {
            if (failing.get()) throw new IllegalStateException("The view's database is down");
        });
    }

    private Timer lag() {
        var lag = tracing.meters()
                .find("eventdriven.subscription.lag")
                .tag("eventdriven.subscription.name", name)
                .timer();
        assertThat(lag).as("Lag of %s", name).isNotNull();

        return lag;
    }

    private static Checkpoint lastEventOf(EventStore.AppendResult appended) {
        assertThat(appended).isInstanceOf(EventStore.AppendResult.Success.class);

        return ((EventStore.AppendResult.Success) appended).lastEvent();
    }

    public record Stuck(String cartId) {}
}
