package io.eventdriven.testing.eventstore;

import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.core.eventstore.Subscription;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.processing.MessageProcessor;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/** Runs each subscription's handler through {@link FailingSubscriptions}, which makes it fail when a test asks. */
public class FailingSubscriptionsEventStore implements EventStore, AutoCloseable {
    private final EventStore store;
    private final FailingSubscriptions failingSubscriptions;
    private final MessageContext context;

    public FailingSubscriptionsEventStore(
            EventStore store, FailingSubscriptions failingSubscriptions, MessageContext context) {
        this.store = store;
        this.failingSubscriptions = failingSubscriptions;
        this.context = context;
    }

    @Override
    public ReadResult read(String streamId) {
        return store.read(streamId);
    }

    @Override
    public AppendResult append(String streamId, Object... events) {
        return store.append(streamId, events);
    }

    @Override
    public AppendResult append(String streamId, ExpectedStreamVersion expectedVersion, Object... events) {
        return store.append(streamId, expectedVersion, events);
    }

    @Override
    public Subscription subscribe(String name, List<Class<?>> types, Consumer<MessageEnvelope<Object>> handler) {
        return store.subscribe(name, types, failingSubscriptions.around(name, types, handler));
    }

    @Override
    public Subscription subscribe(String name, MessageProcessor... processors) {
        return subscribe(name, MessageProcessor.canHandle(processors), MessageProcessor.handle(context, processors));
    }

    @Override
    public void whenCaughtUp(Duration timeout) {
        store.whenCaughtUp(timeout);
    }

    @Override
    public void close() throws Exception {
        if (store instanceof AutoCloseable closeable) closeable.close();
    }
}
