package io.eventdriven.core.commands;

import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

public class CommandHandler<Id, State, Event> {
    private static final Logger logger = LoggerFactory.getLogger(CommandHandler.class);
    private static final String COMMAND_TYPE = "eventdriven.command.type";
    private static final String COMMAND_STATUS = "eventdriven.command.status";
    private static final String EVENT_COUNT = "eventdriven.command.event_count";
    private static final String EVENT_TYPES = "eventdriven.command.event_types";
    private static final String STREAM_NAME = "eventdriven.stream.name";
    private static final String STREAM_VERSION_BEFORE = "eventdriven.stream.version.before";
    private static final String STREAM_VERSION_AFTER = "eventdriven.stream.version.after";

    private static final RetryTemplate retry = new RetryTemplate(RetryPolicy.builder()
            .includes(ConcurrentModificationException.class)
            .maxRetries(2)
            .delay(Duration.ZERO)
            .build());

    private final EventStore eventStore;
    private final MessageContext messageContext;
    private final Function<Id, String> mapToStreamId;
    private final Supplier<State> initial;
    private final BiFunction<State, Event, State> evolve;
    private final CommandHandlingMetrics<Event> metrics;

    public CommandHandler(
            EventStore eventStore,
            MessageContext messageContext,
            Class<?> commands,
            Function<Id, String> mapToStreamId,
            Supplier<State> initial,
            BiFunction<State, Event, State> evolve) {
        this(eventStore, messageContext, commands, mapToStreamId, initial, evolve, (streamId, past, appended) -> {});
    }

    public CommandHandler(
            EventStore eventStore,
            MessageContext messageContext,
            Class<?> commands,
            Function<Id, String> mapToStreamId,
            Supplier<State> initial,
            BiFunction<State, Event, State> evolve,
            CommandHandlingMetrics<Event> metrics) {
        this.eventStore = eventStore;
        this.messageContext = messageContext;
        this.mapToStreamId = mapToStreamId;
        this.initial = initial;
        this.evolve = evolve;
        this.metrics = metrics;

        countAtZero(commands);
    }

    // Prometheus shows no increase for a counter whose first sample is already 1, so each type starts at 0.
    private void countAtZero(Class<?> commands) {
        if (!commands.isSealed())
            throw new IllegalArgumentException("%s must be a sealed interface of the commands".formatted(commands));

        for (var command : commands.getPermittedSubclasses()) {
            handledCounter(command.getSimpleName(), "success");
            handledCounter(command.getSimpleName(), "failure");
        }
    }

    public State get(Id id) {
        return fold(eventsOf(id));
    }

    public <Command> long handle(Id id, Command command, BiFunction<Command, State, Event[]> decide) {
        return retry.invoke(() -> handleOnce(id, command, decide, null, false));
    }

    public <Command> long handleContinuingTrace(Id id, Command command, BiFunction<Command, State, Event[]> decide) {
        return retry.invoke(() -> handleOnce(id, command, decide, null, true));
    }

    public <Command> long handle(
            Id id, long expectedVersion, Command command, BiFunction<Command, State, Event[]> decide) {
        if (expectedVersion < 0)
            throw new ConcurrentModificationException(
                    "Cannot handle a command on stream %s: expected version %s is not a stream version"
                            .formatted(mapToStreamId.apply(id), expectedVersion));

        return handleOnce(id, command, decide, expectedVersion, false);
    }

    private <Command> long handleOnce(
            Id id,
            Command command,
            BiFunction<Command, State, Event[]> decide,
            Long clientVersion,
            boolean continuingTrace) {
        var streamId = mapToStreamId.apply(id);
        var commandType = command.getClass().getSimpleName();
        var events = eventsOf(id);
        var version = events.size() - 1L;

        var handled = handledCounter(commandType, "success");
        var failed = handledCounter(commandType, "failure");

        try (MessageContext.Scope _ = continuingTrace ? scopeOf(commandType, events) : () -> {}) {
            var observation = messageContext
                    .observation("eventdriven.command.handle", "command.handle")
                    .lowCardinalityKeyValue(COMMAND_TYPE, commandType)
                    .highCardinalityKeyValue(STREAM_NAME, streamId)
                    .highCardinalityKeyValue(STREAM_VERSION_BEFORE, String.valueOf(version))
                    .start();

            try (var _ = observation.openScope()) {
                var newEvents = decide.apply(command, fold(events));
                observation
                        .highCardinalityKeyValue(EVENT_COUNT, String.valueOf(newEvents.length))
                        .highCardinalityKeyValue(EVENT_TYPES, typesOf(newEvents));

                var nextVersion = newEvents.length == 0
                        ? (clientVersion != null ? clientVersion : version)
                        : append(
                                streamId,
                                clientVersion != null
                                        ? ExpectedStreamVersion.at(clientVersion)
                                        : toExpectedVersion(version),
                                newEvents);

                if (newEvents.length > 0) recordMetrics(streamId, events, newEvents);

                observation
                        .highCardinalityKeyValue(STREAM_VERSION_AFTER, String.valueOf(nextVersion))
                        .lowCardinalityKeyValue(COMMAND_STATUS, "success");
                handled.increment();
                return nextVersion;
            } catch (RuntimeException failure) {
                observation.lowCardinalityKeyValue(COMMAND_STATUS, "failure").error(failure);
                failed.increment();
                throw failure;
            } finally {
                observation.stop();
            }
        }
    }

    private void recordMetrics(String streamId, List<MessageEnvelope<Object>> pastEvents, Event[] appendedEvents) {
        try {
            metrics.appended(streamId, messagesOf(pastEvents), List.of(appendedEvents));
        } catch (RuntimeException failure) {
            logger.warn(
                    "Recording the metrics of the events appended to {} failed; the events stay stored",
                    streamId,
                    failure);
        }
    }

    private Counter handledCounter(String commandType, String status) {
        return Counter.builder("eventdriven.command.handling.count")
                .description("Commands handled, by type and status")
                .tag(COMMAND_TYPE, commandType)
                .tag(COMMAND_STATUS, status)
                .register(messageContext.meters());
    }

    private MessageContext.Scope scopeOf(String commandType, List<MessageEnvelope<Object>> events) {
        if (commandType == null || events.isEmpty()) return () -> {};

        return messageContext.continuing(
                "handle %s".formatted(commandType), events.getLast().metadata());
    }

    private long append(String streamId, ExpectedStreamVersion expectedVersion, Event[] newEvents) {
        return switch (eventStore.append(streamId, expectedVersion, (Object[]) newEvents)) {
            case EventStore.AppendResult.Success success -> success.nextStreamVersion();
            case EventStore.AppendResult.StreamAlreadyExists alreadyExists ->
                throw new ConcurrentModificationException(
                        "Cannot append to stream %s: expected no stream, but it is at %s"
                                .formatted(streamId, describe(alreadyExists.actual())));
            case EventStore.AppendResult.Conflict conflict ->
                throw new ConcurrentModificationException("Cannot append to stream %s: expected %s, but it is at %s"
                        .formatted(streamId, describe(conflict.expected()), describe(conflict.actual())));
            case EventStore.AppendResult.UnexpectedFailure failure -> throw new RuntimeException(failure.t());
        };
    }

    private List<MessageEnvelope<Object>> eventsOf(Id id) {
        return switch (eventStore.read(mapToStreamId.apply(id))) {
            case EventStore.ReadResult.StreamDoesNotExist ignored -> List.of();
            case EventStore.ReadResult.Success success -> success.events();
            case EventStore.ReadResult.UnexpectedFailure failure -> throw new RuntimeException(failure.t());
        };
    }

    private State fold(List<MessageEnvelope<Object>> events) {
        var state = initial.get();

        for (var event : messagesOf(events)) {
            state = evolve.apply(state, event);
        }

        return state;
    }

    @SuppressWarnings("unchecked")
    private List<Event> messagesOf(List<MessageEnvelope<Object>> events) {
        return events.stream().map(envelope -> (Event) envelope.message()).toList();
    }

    private static String typesOf(Object[] events) {
        return Arrays.stream(events)
                .map(event -> event.getClass().getSimpleName())
                .distinct()
                .collect(Collectors.joining(","));
    }

    private static ExpectedStreamVersion toExpectedVersion(long version) {
        return version < 0 ? ExpectedStreamVersion.noStream() : ExpectedStreamVersion.at(version);
    }

    private static String describe(long version) {
        return version < 0 ? "no stream" : "version %s".formatted(version);
    }

    private static String describe(ExpectedStreamVersion expected) {
        return switch (expected) {
            case ExpectedStreamVersion.NoStream ignored -> "no stream";
            case ExpectedStreamVersion.StreamExists ignored -> "stream exists";
            case ExpectedStreamVersion.Any ignored -> "any version";
            case ExpectedStreamVersion.At at -> describe(at.version());
        };
    }
}
