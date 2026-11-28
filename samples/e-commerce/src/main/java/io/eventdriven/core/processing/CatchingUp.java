package io.eventdriven.core.processing;

import java.time.Duration;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Something that handles messages in the background, such as an event store's subscriptions or a message bus's
 * queues, each under its own name. A test or a tool waits on it until what was published or appended before the call
 * is handled.
 */
public interface CatchingUp {
    /**
     * Waits until each subscription or queue that {@code which} selects by name has caught up, or is failed on a
     * message it keeps retrying and failed on it again during the wait. Returns the failed ones. Fails when the wait
     * takes longer than the timeout.
     */
    List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which);

    /** Waits until everything caught up, and fails naming each subscription or queue that is failed instead. */
    default void whenCaughtUp(Duration timeout) {
        var failed = whenCaughtUp(timeout, name -> true);

        if (!failed.isEmpty())
            throw new IllegalStateException(
                    failed.stream().map(Failed::toString).collect(Collectors.joining("; ")),
                    failed.getFirst().cause());
    }

    default void whenCaughtUp() {
        whenCaughtUp(Duration.ofSeconds(30));
    }

    /** A subscription or queue that failed on the message at the position as many times as it may in a row. */
    record Failed(String name, String position, Throwable cause) {
        @Override
        public String toString() {
            return "'%s' is failed on the message at %s: %s".formatted(name, position, cause);
        }
    }
}
