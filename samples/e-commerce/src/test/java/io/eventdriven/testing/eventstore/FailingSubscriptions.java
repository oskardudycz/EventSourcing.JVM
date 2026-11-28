package io.eventdriven.testing.eventstore;

import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.testing.api.ApiE2ESpecification.TestAction;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Makes store subscriptions throw after their handler ran, so their transaction rolls back as a failed checkpoint save
 * does, and the store delivers the event again. Counts what each subscription got.
 */
public class FailingSubscriptions {
    private record Event(String streamId, Class<?> type) {}

    private record Delivery(String subscriptionName, Event event) {}

    private final Map<String, List<Class<?>>> subscribed = new ConcurrentHashMap<>();
    private final Map<Delivery, AtomicInteger> deliveries = new ConcurrentHashMap<>();
    private final Set<Event> failingOnce = ConcurrentHashMap.newKeySet();
    private final Set<Delivery> failedOnce = ConcurrentHashMap.newKeySet();
    private final Set<Delivery> failingEveryTime = ConcurrentHashMap.newKeySet();

    /** Every subscription that handles the stream's event of this type fails once after its handler ran. */
    public TestStep failOnceAfterHandling(String streamId, Class<?> eventType) {
        return (TestAction) () -> failingOnce.add(new Event(streamId, eventType));
    }

    /** The subscription fails after its handler ran for the stream's event of this type, until {@link #stopFailing()}. */
    public TestStep failEveryTimeAfterHandling(String subscriptionName, String streamId, Class<?> eventType) {
        return (TestAction) () -> failingEveryTime.add(new Delivery(subscriptionName, new Event(streamId, eventType)));
    }

    public TestStep stopFailing() {
        return (TestAction) () -> {
            failingOnce.clear();
            failingEveryTime.clear();
        };
    }

    public List<String> subscriptionsHandling(Class<?> eventType) {
        return subscribed.entrySet().stream()
                .filter(subscription -> subscription.getValue().contains(eventType))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public int deliveriesOf(String subscriptionName, String streamId, Class<?> eventType) {
        var delivered = deliveries.get(new Delivery(subscriptionName, new Event(streamId, eventType)));

        return delivered == null ? 0 : delivered.get();
    }

    Consumer<MessageEnvelope<Object>> around(
            String subscriptionName, List<Class<?>> types, Consumer<MessageEnvelope<Object>> handler) {
        subscribed.put(subscriptionName, types);

        return envelope -> {
            var event = new Event(
                    envelope.metadata().stream().streamId(), envelope.message().getClass());
            var delivery = new Delivery(subscriptionName, event);
            deliveries.computeIfAbsent(delivery, _ -> new AtomicInteger()).incrementAndGet();

            handler.accept(envelope);

            if (failingEveryTime.contains(delivery) || (failingOnce.contains(event) && failedOnce.add(delivery)))
                throw new IllegalStateException("Subscription '%s' failed after handling %s of %s on purpose"
                        .formatted(subscriptionName, event.type().getSimpleName(), event.streamId()));
        };
    }
}
