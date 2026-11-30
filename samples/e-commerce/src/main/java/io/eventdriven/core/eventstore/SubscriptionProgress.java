package io.eventdriven.core.eventstore;

import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.UnreadableMessageException;
import io.eventdriven.core.processing.CatchingUp.Failed;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.NonTransientDataAccessException;

public final class SubscriptionProgress implements Subscription {
    private static final Logger logger = LoggerFactory.getLogger(SubscriptionProgress.class);

    private final String name;
    private final int failedAfterAttempts;
    private final Lock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private @Nullable Checkpoint handled;
    private @Nullable Checkpoint failing;
    private int attempts;
    private long failures;
    private @Nullable Failed failed;

    public SubscriptionProgress(MessageContext context, String name, int failedAfterAttempts) {
        if (failedAfterAttempts < 1)
            throw new IllegalArgumentException(
                    "Subscription '%s' needs at least one attempt before it is failed".formatted(name));

        this.name = name;
        this.failedAfterAttempts = failedAfterAttempts;
        EventStoreObservations.failedState(context, this);
    }

    public String name() {
        return name;
    }

    public void handled(Checkpoint checkpoint) {
        lock.lock();
        try {
            if (handled == null || checkpoint.compareTo(handled) > 0) handled = checkpoint;
            if (failing != null && checkpoint.compareTo(failing) >= 0) recovered();
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Records a failed attempt at the event at the checkpoint. Returns true when the event has to be dead-lettered: it
     * failed as many times as allowed, and the failure happens the same way on every attempt.
     */
    public boolean failed(Checkpoint checkpoint, Throwable cause) {
        lock.lock();
        try {
            attempts = checkpoint.equals(failing) ? attempts + 1 : 1;
            failing = checkpoint;
            failures++;
            changed.signalAll();

            if (attempts < failedAfterAttempts) return false;

            if (failsForGood(cause)) {
                logger.error(
                        "Subscription '{}' dead-lettered the event at {} after {} attempts; it goes on with the next one",
                        name,
                        checkpoint,
                        attempts,
                        cause);
                return true;
            }

            if (failed == null)
                logger.error(
                        "Subscription '{}' is failed on the event at {} after {} attempts; it keeps retrying it",
                        name,
                        checkpoint,
                        attempts,
                        cause);
            failed = new Failed(name, checkpoint.toString(), cause);
            return false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Tells a failure that will happen the same way on every attempt, such as data the database rejects or an event that
     * can't be read, from any other failure, such as a lost connection or an unreachable broker, which may go away.
     */
    public static boolean failsForGood(Throwable cause) {
        for (var current = cause; current != null; current = current.getCause()) {
            if (current instanceof DataAccessResourceFailureException) return false;
            if (current instanceof NonTransientDataAccessException || current instanceof UnreadableMessageException)
                return true;
        }
        return false;
    }

    public Optional<Failed> failure() {
        lock.lock();
        try {
            return Optional.ofNullable(failed);
        } finally {
            lock.unlock();
        }
    }

    long failures() {
        lock.lock();
        try {
            return failures;
        } finally {
            lock.unlock();
        }
    }

    public boolean isFailing() {
        lock.lock();
        try {
            return failing != null;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void whenProcessed(Checkpoint checkpoint, Duration timeout) {
        whenProcessedOrFailed(checkpoint, timeout, failures()).ifPresent(failure -> {
            throw new IllegalStateException(failure.toString(), failure.cause());
        });
    }

    Optional<Failed> whenProcessedOrFailed(Checkpoint checkpoint, Duration timeout, long failuresBefore) {
        var remaining = timeout.toNanos();

        lock.lock();
        try {
            while (handled == null || handled.compareTo(checkpoint) < 0) {
                if (failed != null && failures - failuresBefore >= failedAfterAttempts) return Optional.of(failed);

                if (remaining <= 0)
                    throw new IllegalStateException(
                            "Subscription '%s' didn't handle the event at %s in time".formatted(name, checkpoint));

                remaining = changed.awaitNanos(remaining);
            }
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Waiting for subscription '%s' to handle the event at %s was interrupted"
                            .formatted(name, checkpoint),
                    e);
        } finally {
            lock.unlock();
        }
    }

    private void recovered() {
        if (failed != null)
            logger.info("Subscription '{}' handled the event at {} and is no longer failed", name, failing);

        failing = null;
        attempts = 0;
        failed = null;
    }
}
