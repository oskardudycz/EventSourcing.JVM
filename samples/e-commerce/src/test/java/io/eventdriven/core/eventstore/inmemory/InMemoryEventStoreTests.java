package io.eventdriven.core.eventstore.inmemory;

import static org.assertj.core.api.Assertions.*;

import io.eventdriven.core.eventstore.Checkpoint;
import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.EventStoreTests;
import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.messaging.MessageMetadata;
import io.eventdriven.core.messaging.UnreadableMessageException;
import io.eventdriven.core.messaging.versioning.MessageMapping;
import io.eventdriven.core.messaging.versioning.MessageSerializer;
import io.eventdriven.testing.messaging.TestMessages;
import io.eventdriven.testing.tracing.TestTracing;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

public class InMemoryEventStoreTests extends EventStoreTests {
    protected static MessageSerializer serializer() {
        return TestMessages.serializer(Stream.concat(
                        mappings().stream(), Stream.of(TestMessages.trustingPackageOf(InMemoryEventStoreTests.class)))
                .toList());
    }

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final InMemoryEventStore eventStore = new InMemoryEventStore(
            new MessageContext(Tracer.NOOP, ObservationRegistry.NOOP, meters), serializer(), FAILED_AFTER_ATTEMPTS);
    private final ArrayList<String> log = new ArrayList<>();

    @Override
    protected EventStore eventStore() {
        return eventStore;
    }

    @Override
    protected MeterRegistry meters() {
        return meters;
    }

    @Test
    public void appendStoresEventsThatCanBeReadBack() {
        var opened = new ShoppingCartOpened(cartId, openedAt());
        var added = new ProductItemAdded(cartId, "t-shirt");

        assertThat(eventStore.append(streamId, opened, added).succeeded()).isTrue();

        assertThat(eventsOf(eventStore.read(streamId))).containsExactly(opened, added);
    }

    @Test
    public void appendRoundTripsEventsThroughJsonInsteadOfKeepingTheInstances() {
        var opened = new ShoppingCartOpened(cartId, openedAt());

        eventStore.append(streamId, opened);

        var read = eventsOf(eventStore.read(streamId));

        assertThat(read).containsExactly(opened);
        assertThat(read[0]).isNotSameAs(opened);
    }

    @Test
    public void appendWithoutExpectedRevisionStartsStreamAtRevisionZero() {
        var result = eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        assertThat(result).isEqualTo(new EventStore.AppendResult.Success(0, new Checkpoint(0, 0)));
    }

    @Test
    public void appendReturnsLogPositionOfTheLastAppendedEventAcrossAllStreams() {
        eventStore.append(
                streamId, new ShoppingCartOpened(cartId, openedAt()), new ProductItemAdded(cartId, "t-shirt"));

        var result = eventStore.append("ShoppingCart-cart-2", new ShoppingCartOpened("cart-2", openedAt()));

        assertThat(result).isEqualTo(new EventStore.AppendResult.Success(0, new Checkpoint(0, 2)));
    }

    @Test
    public void subscribersGetTheStreamAndLogPositionOfEachEvent() {
        var metadata = new ArrayList<MessageMetadata>();
        eventStore.subscribe(
                "ShoppingCartOpened", List.of(ShoppingCartOpened.class), envelope -> metadata.add(envelope.metadata()));
        eventStore.subscribe(
                "ProductItemAdded", List.of(ProductItemAdded.class), envelope -> metadata.add(envelope.metadata()));

        eventStore.append(
                streamId, new ShoppingCartOpened(cartId, openedAt()), new ProductItemAdded(cartId, "t-shirt"));
        eventStore.append("ShoppingCart-cart-2", new ShoppingCartOpened("cart-2", openedAt()));

        assertThat(metadata)
                .extracting(
                        each -> each.stream().streamId(),
                        each -> each.stream().streamPosition(),
                        each -> each.stream().logPosition())
                .containsExactly(
                        tuple(streamId, 0L, 0L), tuple(streamId, 1L, 1L), tuple("ShoppingCart-cart-2", 0L, 2L));
    }

    @Test
    public void notifiesSubscribersOfAppendedEventsInOrder() {
        eventStore.subscribe(
                "ShoppingCartOpened",
                List.of(ShoppingCartOpened.class),
                envelope -> log.add("opened:" + ((ShoppingCartOpened) envelope.message()).cartId()));
        eventStore.subscribe(
                "ProductItemAdded",
                List.of(ProductItemAdded.class),
                envelope -> log.add("added:" + ((ProductItemAdded) envelope.message()).productId()));

        eventStore.append(
                streamId, new ShoppingCartOpened(cartId, openedAt()), new ProductItemAdded(cartId, "t-shirt"));

        assertThat(log).containsExactly("opened:" + cartId, "added:t-shirt");
    }

    @Test
    public void runsMiddlewareForEveryEventBeforeItsSubscribers() {
        eventStore.use(message -> log.add("middleware:" + message.getClass().getSimpleName()));
        eventStore.subscribe("ShoppingCartOpened", List.of(ShoppingCartOpened.class), envelope -> log.add("opened"));
        eventStore.subscribe("ProductItemAdded", List.of(ProductItemAdded.class), envelope -> log.add("added"));

        eventStore.append(
                streamId, new ShoppingCartOpened(cartId, openedAt()), new ProductItemAdded(cartId, "t-shirt"));

        assertThat(log)
                .containsExactly(
                        "middleware:ShoppingCartOpened", "opened",
                        "middleware:ProductItemAdded", "added");
    }

    @Test
    public void notifiesAllSubscribersOfTheTypeInRegistrationOrder() {
        eventStore.subscribe("first", List.of(ShoppingCartOpened.class), envelope -> log.add("first"));
        eventStore.subscribe("second", List.of(ShoppingCartOpened.class), envelope -> log.add("second"));

        eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        assertThat(log).containsExactly("first", "second");
    }

    @Test
    public void appendFromInsideASubscriberIsDeliveredAfterTheEventBeingHandled() {
        eventStore.subscribe("ShoppingCartOpened", List.of(ShoppingCartOpened.class), envelope -> {
            log.add("opened:start");
            eventStore.append("ShoppingCart-cart-2", new ProductItemAdded("cart-2", "t-shirt"));
            log.add("opened:end");
        });
        eventStore.subscribe(
                "ProductItemAdded",
                List.of(ProductItemAdded.class),
                envelope -> log.add("added:" + ((ProductItemAdded) envelope.message()).cartId()));

        eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()), new ProductItemAdded(cartId, "hoodie"));

        assertThat(log).containsExactly("opened:start", "opened:end", "added:" + cartId, "added:cart-2");
    }

    @Test
    public void failingSubscriberDoesNotFailTheAppendNorStopOtherSubscribers() {
        eventStore.subscribe("ShoppingCartOpened", List.of(ShoppingCartOpened.class), envelope -> {
            throw new TransientDataAccessResourceException("projection is down");
        });
        eventStore.subscribe("other", List.of(ShoppingCartOpened.class), envelope -> log.add("other"));

        var result = eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        assertThat(result.succeeded()).isTrue();
        assertThat(log).containsExactly("other");
    }

    @Test
    public void failedEventIsDeliveredAgainOnTheNextAppendBeforeNewerEvents() {
        var attempts = new int[] {0};
        eventStore.subscribe("ProductItemAdded", List.of(ProductItemAdded.class), envelope -> {
            if (attempts[0]++ == 0) throw new TransientDataAccessResourceException("broker is down");

            log.add("added:" + ((ProductItemAdded) envelope.message()).productId());
        });

        eventStore.append(streamId, new ProductItemAdded(cartId, "hoodie"), new ProductItemAdded(cartId, "t-shirt"));

        assertThat(log).isEmpty();

        eventStore.append(streamId, ExpectedStreamVersion.any(), new ProductItemAdded(cartId, "socks"));

        assertThat(log).containsExactly("added:hoodie", "added:t-shirt", "added:socks");
    }

    @Test
    public void aNewStoreStartsItsSubscriptionsFromTheBeginningWithoutCheckpoints() {
        eventStore.subscribe("cart-events", List.of(ShoppingCartOpened.class), envelope -> log.add("first store"));
        eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()));
        var restarted = new InMemoryEventStore(TestTracing.untraced(), serializer());

        restarted.subscribe("cart-events", List.of(ShoppingCartOpened.class), envelope -> log.add("restarted store"));
        restarted.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        assertThat(log).containsExactly("first store", "restarted store");
    }

    @Test
    public void readingAnEventOfAnUntrustedPackageFailsNamingTheType() {
        var untrusting = new InMemoryEventStore(TestTracing.untraced(), TestMessages.serializer(new MessageMapping()));
        untrusting.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        assertThatThrownBy(() -> untrusting.read(streamId))
                .isInstanceOf(UnreadableMessageException.class)
                .hasMessageContaining(ShoppingCartOpened.class.getName());
    }

    @Test
    public void subscriberAddedLaterCatchesUpFromTheStartOfTheLog() {
        eventStore.append(streamId, new ShoppingCartOpened(cartId, openedAt()));

        eventStore.subscribe("ShoppingCartOpened", List.of(ShoppingCartOpened.class), envelope -> log.add("opened"));
        eventStore.subscribe("ProductItemAdded", List.of(ProductItemAdded.class), envelope -> log.add("added"));

        eventStore.append(streamId, ExpectedStreamVersion.any(), new ProductItemAdded(cartId, "t-shirt"));

        assertThat(log).containsExactly("opened", "added");
    }

    private static OffsetDateTime openedAt() {
        return OffsetDateTime.of(2024, 5, 1, 10, 15, 30, 0, ZoneOffset.ofHours(2));
    }

    private static Object[] eventsOf(EventStore.ReadResult result) {
        assertThat(result).isInstanceOf(EventStore.ReadResult.Success.class);

        return ((EventStore.ReadResult.Success) result)
                .events().stream().map(MessageEnvelope::message).toArray();
    }

    sealed interface ShoppingCartEvent {}

    record ShoppingCartOpened(String cartId, OffsetDateTime openedAt) implements ShoppingCartEvent {}

    record ProductItemAdded(String cartId, String productId) implements ShoppingCartEvent {}
}
