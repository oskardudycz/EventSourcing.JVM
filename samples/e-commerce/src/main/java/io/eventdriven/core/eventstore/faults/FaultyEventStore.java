package io.eventdriven.core.eventstore.faults;

import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.core.eventstore.Subscription;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.processing.MessageProcessor;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class FaultyEventStore implements EventStore, AutoCloseable {
    private final EventStore store;
    private final SubscriptionFaults faults;
    private final MessageContext context;

    public FaultyEventStore(EventStore store, SubscriptionFaults faults, MessageContext context) {
        this.store = store;
        this.faults = faults;
        this.context = context;
    }

    public EventStore decorated() {
        return store;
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
        return store.subscribe(name, types, faults.around(name, types, handler));
    }

    @Override
    public Subscription subscribe(String name, MessageProcessor... processors) {
        return subscribe(name, MessageProcessor.canHandle(processors), MessageProcessor.handle(context, processors));
    }

    @Override
    public List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which) {
        return store.whenCaughtUp(timeout, which);
    }

    @Override
    public void close() throws Exception {
        if (store instanceof AutoCloseable closeable) closeable.close();
    }
}
