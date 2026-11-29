package io.eventdriven.core.messaging.faults;

import io.eventdriven.core.messaging.ConsumersPerQueue;
import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.messaging.faults.MessageFaults.Delay;
import io.eventdriven.core.messaging.faults.MessageFaults.DeliverTwice;
import io.eventdriven.core.messaging.faults.MessageFaults.FailEveryPublish;
import io.eventdriven.core.messaging.faults.MessageFaults.Fault;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.core.messaging.faults.MessageFaults.SlowHandling;
import io.eventdriven.core.processing.MessageProcessor;
import io.eventdriven.core.time.ClockHolds;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.Lifecycle;
import org.springframework.context.SmartLifecycle;

public class FaultyMessageBus implements MessageBus, ConsumersPerQueue, SmartLifecycle, AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(FaultyMessageBus.class);

    private final MessageBus bus;
    private final MessageFaults faults;
    private final MessageContext context;
    private final ScheduledExecutorService delayed = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("delayed-messages").daemon().factory());
    private final Set<CompletableFuture<Void>> waiting = ConcurrentHashMap.newKeySet();
    private final Queue<Pending> pending = new ConcurrentLinkedQueue<>();
    private final ClockHolds holds;

    private volatile boolean running;

    public FaultyMessageBus(MessageBus bus, MessageFaults faults, MessageContext context, ClockHolds holds) {
        this.holds = holds;
        this.bus = bus;
        this.faults = faults;
        this.context = context;
        holds.onClockMoved(this::releaseDue);
        delayed.scheduleWithFixedDelay(holds::clockMoved, 50, 50, TimeUnit.MILLISECONDS);
    }

    public MessageBus decorated() {
        return bus;
    }

    @Override
    public boolean supportsMoreThanOne() {
        return bus instanceof ConsumersPerQueue consumers && consumers.supportsMoreThanOne();
    }

    @Override
    public int consumersPerQueue() {
        return bus instanceof ConsumersPerQueue consumers ? consumers.consumersPerQueue() : 1;
    }

    @Override
    public void consumersPerQueue(int count) {
        if (!(bus instanceof ConsumersPerQueue consumers))
            throw new IllegalStateException("Only Kafka and RabbitMQ run more than one consumer per queue");

        consumers.consumersPerQueue(count);
    }

    @Override
    public <Message> void publish(List<Message> messages) {
        var customerId = context.customerId();
        var hitting = messages.stream()
                .map(message -> faults.hitting(message, customerId))
                .toList();

        if (hitting.stream().allMatch(List::isEmpty)) {
            bus.publish(messages);
            return;
        }

        if (hitting.stream().flatMap(List::stream).anyMatch(FailEveryPublish.class::isInstance))
            throw new UncheckedIOException(new ConnectException("The message broker is unreachable"));

        for (var position = 0; position < messages.size(); position++)
            publish(messages.get(position), position, hitting.get(position));
    }

    private void publish(Object message, int position, List<Fault> hitting) {
        Runnable send = () -> {
            try (var _ = context.publishingAtBatchPosition(position);
                    MessageContext.Scope _ = hitting.stream().anyMatch(RemoveTraceContext.class::isInstance)
                            ? context.withoutTraceContext()
                            : () -> {}) {
                bus.publish(List.of(message));
                if (hitting.stream().anyMatch(DeliverTwice.class::isInstance)) bus.publish(List.of(message));
            }
        };

        for (var fault : hitting)
            if (fault instanceof Delay delay) {
                later(context.inCurrentContext(send), delay.by());
                return;
            }

        send.run();
    }

    private void later(Runnable send, Duration delay) {
        pending.add(new Pending(holds.now().plus(delay), send));
    }

    private record Pending(OffsetDateTime dueAt, Runnable send) {}

    private void releaseDue() {
        var now = holds.now();

        for (var message : pending) {
            if (message.dueAt().isAfter(now) || !pending.remove(message)) continue;

            var sent = new CompletableFuture<Void>();
            waiting.add(sent);
            try {
                message.send().run();
            } catch (RuntimeException e) {
                logger.error("Publishing a delayed message failed", e);
            } finally {
                waiting.remove(sent);
                sent.complete(null);
            }
        }
    }

    public int delayedMessages() {
        return pending.size();
    }

    public int heldHandlers() {
        return holds.held();
    }

    @Override
    public MessageBus subscribe(String queue, List<Class<?>> types, Consumer<MessageEnvelope<Object>> handler) {
        bus.subscribe(queue, types, slowedWhenFaulty(queue, handler));
        return this;
    }

    @Override
    public MessageBus subscribe(String queue, MessageProcessor... processors) {
        return subscribe(queue, MessageProcessor.canHandle(processors), MessageProcessor.handle(context, processors));
    }

    private Consumer<MessageEnvelope<Object>> slowedWhenFaulty(
            String queue, Consumer<MessageEnvelope<Object>> handler) {
        return envelope -> {
            var customerId = Optional.ofNullable(envelope.metadata().customerId());
            faults.hitting(envelope.message(), customerId).stream()
                    .filter(SlowHandling.class::isInstance)
                    .map(SlowHandling.class::cast)
                    .forEach(slow -> holdUntil(queue, holds.now().plus(slow.by()), slow));

            handler.accept(envelope);
        };
    }

    private void holdUntil(String queue, OffsetDateTime dueAt, SlowHandling slow) {
        holds.holdUntil(queue, dueAt, () -> faults.isOn(slow));
    }

    @Override
    public void use(Consumer<MessageEnvelope<Object>> middleware) {
        bus.use(middleware);
    }

    @Override
    public List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which) {
        var deadline = Instant.now().plus(timeout);
        releaseDue();
        holds.waitForTheHoldsThatAreDue(deadline);

        try {
            CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new))
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Waiting for the delayed messages was interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("The delayed messages weren't published in time", e);
        }

        return bus.whenCaughtUp(Duration.between(Instant.now(), deadline), which.and(queue -> !holds.isHeld(queue)));
    }

    @Override
    public void start() {
        if (bus instanceof Lifecycle lifecycle) lifecycle.start();
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        if (bus instanceof Lifecycle lifecycle) lifecycle.stop();
    }

    @Override
    public void stop(Runnable callback) {
        running = false;
        if (bus instanceof SmartLifecycle lifecycle) lifecycle.stop(callback);
        else callback.run();
    }

    @Override
    public boolean isRunning() {
        return bus instanceof Lifecycle lifecycle ? lifecycle.isRunning() : running;
    }

    @Override
    public void close() throws Exception {
        delayed.shutdownNow();
        if (bus instanceof AutoCloseable closeable) closeable.close();
    }
}
