package io.eventdriven.core.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

public class MessageContext {
    public static final String CORRELATION_ID = "correlationId";
    public static final String CAUSATION_ID = "causationId";
    public static final String CUSTOMER_ID = "customerId";
    public static final String HANDLED_MESSAGE_ID = "handledMessageId";
    private static final String MESSAGE_ID_ATTRIBUTE = "messaging.message.id";
    private static final String CORRELATION_ID_ATTRIBUTE = "messaging.message.correlation_id";
    private static final String CAUSATION_ID_ATTRIBUTE = "messaging.message.causation_id";
    private static final String PROCESSOR_TYPE_ATTRIBUTE = "eventdriven.processor.type";
    private static final String PROCESSOR_NAME_ATTRIBUTE = "eventdriven.processor.name";
    private static final Map<String, String> PROCESSOR_VERBS =
            Map.of("projection", "project", "forwarder", "forward", "reactor", "react");

    private final Tracer tracer;
    private final ObservationRegistry observations;
    private final MeterRegistry meters;
    private final ThreadLocal<Boolean> withoutTraceContext = ThreadLocal.withInitial(() -> false);
    private final ThreadLocal<@Nullable BatchPosition> batchPosition = new ThreadLocal<>();

    private record BatchPosition(String handledMessageId, int position) {}

    public MessageContext(Tracer tracer, ObservationRegistry observations, MeterRegistry meters) {
        this.tracer = tracer;
        this.observations = observations;
        this.meters = meters;
    }

    public MeterRegistry meters() {
        return meters;
    }

    public Observation observation(String name, String contextualName) {
        var observation = Observation.createNotStarted(name, observations).contextualName(contextualName);
        baggage(CORRELATION_ID).ifPresent(id -> observation.highCardinalityKeyValue(CORRELATION_ID_ATTRIBUTE, id));
        baggage(CAUSATION_ID).ifPresent(id -> observation.highCardinalityKeyValue(CAUSATION_ID_ATTRIBUTE, id));

        return observation;
    }

    /** Runs one processor's handling of the current message as its own span, named after what it does. */
    public void processing(String processorType, String processorName, Runnable handle) {
        var verb = PROCESSOR_VERBS.getOrDefault(processorType, "process");

        observation("eventdriven.processor.handle", verb + " " + processorName)
                .lowCardinalityKeyValue(PROCESSOR_TYPE_ATTRIBUTE, processorType)
                .lowCardinalityKeyValue(PROCESSOR_NAME_ATTRIBUTE, processorName)
                .observe(handle);
    }

    public MessageValues inherit() {
        var correlationId = baggage(CORRELATION_ID).orElseGet(MessageContext::newId);
        var causationId = baggage(CAUSATION_ID).orElse(correlationId);
        var span = tracer.currentSpan();

        return new MessageValues(
                newId(),
                correlationId,
                causationId,
                baggage(CUSTOMER_ID).orElse(null),
                span != null ? nonBlank(span.context().traceId()) : null,
                span != null ? nonBlank(span.context().spanId()) : null);
    }

    public MessageValues inheritForPublished(String typeName, int position) {
        var values = inherit();

        return baggage(HANDLED_MESSAGE_ID)
                .map(handledMessageId -> values.withMessageId(
                        derivedId(handledMessageId, typeName, positionInBatch(handledMessageId, position))))
                .orElse(values);
    }

    public Scope publishingAtBatchPosition(int position) {
        var before = batchPosition.get();
        baggage(HANDLED_MESSAGE_ID)
                .ifPresent(handledMessageId -> batchPosition.set(new BatchPosition(handledMessageId, position)));

        return () -> batchPosition.set(before);
    }

    private int positionInBatch(String handledMessageId, int position) {
        var batch = batchPosition.get();

        return batch != null && batch.handledMessageId().equals(handledMessageId)
                ? batch.position() + position
                : position;
    }

    public Scope handling(String messageId, String correlationId) {
        var handled = tracer.createBaggageInScope(HANDLED_MESSAGE_ID, messageId);
        var scope = baggageScope(correlationId, messageId);

        return () -> {
            scope.close();
            handled.close();
        };
    }

    public Scope publishing(MessageValues values) {
        return publishing(values.correlationId(), values.causationId(), values.customerId());
    }

    /** Gives the messages published in the scope these ids, so they join the flow the ids belong to. */
    public Scope publishing(String correlationId, String causationId, @Nullable String customerId) {
        var scope = baggageScope(correlationId, causationId);
        var customer = customerScope(customerId);

        return () -> {
            customer.close();
            scope.close();
        };
    }

    public Scope forCustomer(String customerId) {
        return customerScope(customerId);
    }

    public Optional<String> customerId() {
        return baggage(CUSTOMER_ID);
    }

    public Scope withoutTraceContext() {
        var before = withoutTraceContext.get();
        withoutTraceContext.set(true);

        return () -> withoutTraceContext.set(before);
    }

    public boolean sendsTraceContext() {
        return !withoutTraceContext.get();
    }

    public Scope outsideOfTheTrace() {
        var scope = tracer.withSpan(null);

        return scope::close;
    }

    public Runnable inCurrentContext(Runnable task) {
        return tracer.currentTraceContext().wrap(task);
    }

    /** Runs the handling of a received message as its own span, which records the failure when the handling fails. */
    public void handle(String stepName, MessageMetadata metadata, Runnable handling) {
        var step = startStep(stepName, metadata)
                .tag(MESSAGE_ID_ATTRIBUTE, metadata.messageId())
                .tag(CORRELATION_ID_ATTRIBUTE, metadata.correlationId())
                .tag(CAUSATION_ID_ATTRIBUTE, metadata.causationId());

        try (var _ = stepScope(
                step, metadata.customerId(), () -> handling(metadata.messageId(), metadata.correlationId()))) {
            try {
                handling.run();
            } catch (RuntimeException | Error failure) {
                step.error(failure);
                throw failure;
            }
        }
    }

    public Scope continuing(String stepName, MessageMetadata lastEvent) {
        var handledMessageId = baggage(HANDLED_MESSAGE_ID);
        var step = startStep(stepName, lastEvent).tag(CORRELATION_ID_ATTRIBUTE, lastEvent.correlationId());
        handledMessageId.ifPresent(messageId -> step.tag(MESSAGE_ID_ATTRIBUTE, messageId));

        return stepScope(
                step,
                lastEvent.customerId(),
                () -> handledMessageId
                        .map(messageId -> handling(messageId, lastEvent.correlationId()))
                        .orElseGet(() -> baggageScope(lastEvent.correlationId(), lastEvent.correlationId())));
    }

    public MessageMetadata received(String messageId, MessageSource source) {
        var correlationId = baggage(CORRELATION_ID).orElseGet(MessageContext::newId);
        var span = tracer.currentSpan();

        return new MessageMetadata(
                messageId,
                correlationId,
                baggage(CAUSATION_ID).orElse(correlationId),
                baggage(CUSTOMER_ID).orElse(null),
                span != null ? nonBlank(span.context().traceId()) : null,
                span != null ? nonBlank(span.context().spanId()) : null,
                source);
    }

    private Scope stepScope(Span step, @Nullable String customerId, Supplier<Scope> messageScopeFactory) {
        var stepScope = tracer.withSpan(step);
        var customerScope = customerScope(customerId);
        var messageScope = messageScopeFactory.get();

        return () -> {
            messageScope.close();
            customerScope.close();
            stepScope.close();
            step.end();
        };
    }

    private Scope customerScope(@Nullable String customerId) {
        if (customerId == null) return () -> {};

        var customer = tracer.createBaggageInScope(CUSTOMER_ID, customerId);
        return customer::close;
    }

    private Scope baggageScope(String correlationId, String causationId) {
        var correlation = tracer.createBaggageInScope(CORRELATION_ID, correlationId);
        var causation = tracer.createBaggageInScope(CAUSATION_ID, causationId);

        return () -> {
            causation.close();
            correlation.close();
        };
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    private Span startStep(String stepName, MessageMetadata metadata) {
        if (metadata.traceId() == null || metadata.spanId() == null)
            return tracer.nextSpan().name(stepName).start();

        var parent = tracer.traceContextBuilder()
                .traceId(metadata.traceId())
                .spanId(metadata.spanId())
                .sampled(true)
                .build();

        return tracer.spanBuilder().setParent(parent).name(stepName).start();
    }

    private Optional<String> baggage(String name) {
        var baggage = tracer.getBaggage(name);

        return baggage != null ? Optional.ofNullable(baggage.get()) : Optional.empty();
    }

    private static String derivedId(String handledMessageId, String typeName, int position) {
        var name = "%s:%s:%d".formatted(handledMessageId, typeName, position);

        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static @Nullable String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
