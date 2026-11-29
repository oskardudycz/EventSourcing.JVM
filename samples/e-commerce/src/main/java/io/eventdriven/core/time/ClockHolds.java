package io.eventdriven.core.time;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Holds work until the application's clock reaches a time. A caller holds with {@link #holdUntil}, and whoever moves
 * the clock calls {@link #clockMoved}, which wakes the held work and runs the listeners. On a clock that moves by
 * itself, a held caller checks the clock again every {@link #RECHECK}.
 */
public final class ClockHolds {
    public static final Duration RECHECK = Duration.ofMillis(50);

    private record Held(String name, OffsetDateTime dueAt) {}

    private final Supplier<OffsetDateTime> now;
    private final Object monitor = new Object();
    private final List<Held> held = new CopyOnWriteArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public ClockHolds(Supplier<OffsetDateTime> now) {
        this.now = now;
    }

    public OffsetDateTime now() {
        return now.get();
    }

    public void onClockMoved(Runnable listener) {
        listeners.add(listener);
    }

    public void clockMoved() {
        listeners.forEach(Runnable::run);
        synchronized (monitor) {
            monitor.notifyAll();
        }
    }

    public void holdUntil(String name, OffsetDateTime dueAt, BooleanSupplier stillWanted) {
        var holding = new Held(name, dueAt);
        held.add(holding);
        try {
            synchronized (monitor) {
                while (stillWanted.getAsBoolean() && now.get().isBefore(dueAt)) monitor.wait(RECHECK.toMillis());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Holding until the clock reaches " + dueAt + " was interrupted", e);
        } finally {
            held.remove(holding);
        }
    }

    public int held() {
        return held.size();
    }

    public boolean isHeld(String name) {
        return held.stream().anyMatch(holding -> holding.name().equals(name));
    }

    public void waitForTheHoldsThatAreDue(Instant deadline) {
        while (held.stream().anyMatch(holding -> !holding.dueAt().isAfter(now.get()))) {
            if (Instant.now().isAfter(deadline))
                throw new IllegalStateException("The held work wasn't released in time");
            Thread.onSpinWait();
        }
    }
}
