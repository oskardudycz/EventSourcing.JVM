package io.eventdriven.core.eventstore.faults;

import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.time.ClockHolds;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessResourceException;

public class SubscriptionFaults {
    public record EventMatch(
            @Nullable String subscription,
            Class<?> type,
            @Nullable String customerId) {
        public static EventMatch of(String subscription, Class<?> type, String customerId) {
            return new EventMatch(subscription, type, customerId);
        }

        public static EventMatch inEverySubscription(Class<?> type, String customerId) {
            return new EventMatch(null, type, customerId);
        }

        boolean matches(String subscription, MessageEnvelope<Object> envelope) {
            return (this.subscription == null || this.subscription.equals(subscription))
                    && type.isInstance(envelope.message())
                    && (customerId == null
                            || customerId.equals(envelope.metadata().customerId()));
        }
    }

    public sealed interface Fault {
        EventMatch match();
    }

    public record FailOnceAfterHandling(EventMatch match) implements Fault {}

    public record FailEveryWrite(EventMatch match) implements Fault {}

    public record SlowWrite(EventMatch match, Duration by) implements Fault {}

    private record Delivery(String subscription, String streamId, Class<?> type) {}

    private record Failure(String subscription, String messageId) {}

    private final ClockHolds holds;
    private final Set<Fault> switchedOn = ConcurrentHashMap.newKeySet();
    private final Map<String, List<Class<?>>> subscribed = new ConcurrentHashMap<>();
    private final Map<Delivery, AtomicInteger> deliveries = new ConcurrentHashMap<>();
    private final Set<Failure> failedOnce = ConcurrentHashMap.newKeySet();

    public SubscriptionFaults() {
        this(new ClockHolds(OffsetDateTime::now));
    }

    public SubscriptionFaults(ClockHolds holds) {
        this.holds = holds;
    }

    boolean hasSlowWrites() {
        return switchedOn.stream().anyMatch(SlowWrite.class::isInstance);
    }

    public int heldWrites() {
        return holds.held();
    }

    void waitForTheHoldsThatAreDue(Instant deadline) {
        holds.waitForTheHoldsThatAreDue(deadline);
    }

    public void switchOn(Fault fault) {
        switchedOn.add(fault);
    }

    public void switchOffEverything() {
        switchedOn.clear();
        holds.clockMoved();
    }

    public void switchOff(Fault fault) {
        switchedOn.remove(fault);
    }

    public boolean isOn(Fault fault) {
        return switchedOn.contains(fault);
    }

    public List<String> subscriptionsHandling(Class<?> type) {
        return subscribed.entrySet().stream()
                .filter(subscription ->
                        subscription.getValue().stream().anyMatch(handled -> handled.isAssignableFrom(type)))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public int deliveriesOf(String subscription, String streamId, Class<?> type) {
        var delivered = deliveries.get(new Delivery(subscription, streamId, type));

        return delivered == null ? 0 : delivered.get();
    }

    Consumer<MessageEnvelope<Object>> around(
            String subscription, List<Class<?>> types, Consumer<MessageEnvelope<Object>> handler) {
        subscribed.put(subscription, List.copyOf(types));

        return envelope -> {
            var hitting = switchedOn.stream()
                    .filter(fault -> fault.match().matches(subscription, envelope))
                    .toList();

            if (hitting.isEmpty()) {
                handler.accept(envelope);
                return;
            }

            deliveries
                    .computeIfAbsent(
                            new Delivery(
                                    subscription,
                                    envelope.metadata().stream().streamId(),
                                    envelope.message().getClass()),
                            _ -> new AtomicInteger())
                    .incrementAndGet();

            handler.accept(envelope);

            for (var fault : hitting) {
                switch (fault) {
                    case SlowWrite slow ->
                        holds.holdUntil(subscription, holds.now().plus(slow.by()), () -> switchedOn.contains(slow));
                    case FailEveryWrite _ -> throw writeFailed();
                    case FailOnceAfterHandling _ -> {
                        if (failedOnce.add(
                                new Failure(subscription, envelope.metadata().messageId()))) throw writeFailed();
                    }
                }
            }
        };
    }

    private static TransientDataAccessResourceException writeFailed() {
        return new TransientDataAccessResourceException("The database connection was lost before the commit");
    }
}
