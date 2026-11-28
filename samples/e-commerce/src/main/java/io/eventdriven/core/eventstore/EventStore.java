package io.eventdriven.core.eventstore;

import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.processing.CatchingUp;
import io.eventdriven.core.processing.MessageProcessor;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

public interface EventStore extends CatchingUp {
    ReadResult read(String streamId);

    AppendResult append(String streamId, Object... events);

    AppendResult append(String streamId, ExpectedStreamVersion expectedVersion, Object... events);

    Subscription subscribe(String name, List<Class<?>> types, Consumer<MessageEnvelope<Object>> handler);

    /**
     * Subscribes processors to the events they can handle. For each event, every processor that can handle it runs, in
     * order, each in its own span.
     */
    Subscription subscribe(String name, MessageProcessor... processors);

    /**
     * Waits until each selected subscription has handled the events of its types that this store appended before the
     * call, and the events that subscriptions appended while it waited, or failed again during the wait on an event it
     * is failed on. Returns the failed ones. Fails when the wait takes longer than the timeout.
     */
    @Override
    List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which);

    sealed interface ReadResult {
        record Success(List<MessageEnvelope<Object>> events) implements ReadResult {}

        record StreamDoesNotExist() implements ReadResult {}

        record UnexpectedFailure(Throwable t) implements ReadResult {}

        default Boolean succeeded() {
            return this instanceof ReadResult.Success;
        }
    }

    sealed interface AppendResult {
        record Success(long nextStreamVersion, Checkpoint lastEvent) implements AppendResult {}

        record StreamAlreadyExists(long actual) implements AppendResult {}

        record Conflict(ExpectedStreamVersion expected, long actual) implements AppendResult {}

        record UnexpectedFailure(Throwable t) implements AppendResult {}

        default Boolean succeeded() {
            return this instanceof Success;
        }
    }
}
