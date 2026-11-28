package io.eventdriven.core.eventstore;

import io.eventdriven.core.processing.CatchingUp.Failed;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

public final class SubscriptionsCatchUp {
    private record Watched(Set<String> typeNames, SubscriptionProgress progress) {}

    private final Map<String, Checkpoint> lastAppended = new ConcurrentHashMap<>();
    private final List<Watched> subscriptions = new CopyOnWriteArrayList<>();
    private final AtomicLong appends = new AtomicLong();

    public void subscribed(Set<String> typeNames, SubscriptionProgress progress) {
        subscriptions.add(new Watched(typeNames, progress));
    }

    public void appended(String typeName, Checkpoint checkpoint) {
        lastAppended.merge(typeName, checkpoint, (current, next) -> next.compareTo(current) > 0 ? next : current);
        appends.incrementAndGet();
    }

    public List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which) {
        return whenCaughtUp(timeout, which, () -> {});
    }

    public List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which, Runnable beforeEachRound) {
        var deadline = System.nanoTime() + timeout.toNanos();
        var failuresBefore = new HashMap<SubscriptionProgress, Long>();
        for (var watched : subscriptions)
            failuresBefore.put(watched.progress(), watched.progress().failures());
        beforeEachRound.run();
        var seen = appends.get();

        while (true) {
            var failed = new ArrayList<Failed>();

            for (var watched : subscriptions) {
                if (!which.test(watched.progress().name())) continue;

                var target = watched.typeNames().stream()
                        .map(lastAppended::get)
                        .filter(Objects::nonNull)
                        .max(Comparator.naturalOrder());

                if (target.isEmpty()) continue;

                watched.progress()
                        .whenProcessedOrFailed(
                                target.get(),
                                Duration.ofNanos(Math.max(0, deadline - System.nanoTime())),
                                failuresBefore.getOrDefault(watched.progress(), 0L))
                        .ifPresent(failed::add);
            }

            beforeEachRound.run();
            var current = appends.get();

            if (current == seen) return failed;

            if (System.nanoTime() >= deadline)
                throw new IllegalStateException(
                        "Subscriptions kept appending events for longer than %s".formatted(timeout));

            seen = current;
        }
    }
}
