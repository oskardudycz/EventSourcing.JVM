package io.eventdriven.core.eventstore.postgresql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariDataSource;
import io.eventdriven.core.eventstore.DurableEventStoreTests;
import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.EventStore.AppendResult;
import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.core.messaging.UnreadableMessageException;
import io.eventdriven.core.messaging.versioning.MessageSerializer;
import io.eventdriven.core.processing.RetryBackOff;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.testing.projections.ProjectionsDatabase;
import io.eventdriven.testing.tracing.TestTracing;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.EventData;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;

public class PostgreSQLEventStoreTests extends DurableEventStoreTests {
    private static final Duration POLL_INTERVAL = Duration.ofMillis(50);

    private final TestTracing tracing = new TestTracing();
    private static final HikariDataSource dataSource = PostgreSQLTestDatabase.dataSource();
    private final List<PostgreSQLEventStore> stores = new ArrayList<>();
    private final PostgreSQLEventStore eventStore = newStore(ProjectionsDatabase.H2, POLL_INTERVAL);

    @Override
    protected EventStore eventStore() {
        return eventStore;
    }

    @Override
    protected MeterRegistry meters() {
        return tracing.meters();
    }

    @Override
    protected EventStore newStore(ProjectionsDatabase projections, MessageSerializer serializer) {
        return newStore(projections, serializer, POLL_INTERVAL);
    }

    @Override
    protected void close(EventStore store) {
        ((PostgreSQLEventStore) store).close();
    }

    @Override
    protected void appendRawEvent(String streamId, String typeName, String json) {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("""
                        select success from append_to_stream(
                            array[?::text], array[?::text], array['{}'::text], array[1],
                            array[?::text], array['E'::text], ?, 'ShoppingCart', 'any', -1)
                        """)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, json);
            statement.setString(3, typeName);
            statement.setString(4, streamId);
            statement.executeQuery();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    protected List<String> storedTypeNamesOf(String streamId) {
        return new JdbcTemplate(dataSource)
                .queryForList(
                        "select message_type from messages where stream_id = ? order by stream_position",
                        String.class,
                        streamId);
    }

    @AfterEach
    void closeStores() {
        stores.forEach(PostgreSQLEventStore::close);
    }

    @AfterAll
    static void closeDataSource() {
        dataSource.close();
    }

    @Test
    public void readingAnEventWithUnreadableMetadataFailsNamingTheType() throws SQLException {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("""
                        select success from append_to_stream(
                            array[?::text], array['{}'::text], array['[1]'::text], array[1],
                            array[?::text], array['E'::text], ?, 'ShoppingCart', 'any', -1)
                        """)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, CartOpenedAt.class.getName());
            statement.setString(3, streamId);
            statement.executeQuery();
        }

        assertThatThrownBy(() -> eventStore.read(streamId))
                .isInstanceOf(UnreadableMessageException.class)
                .hasMessageContaining(CartOpenedAt.class.getName());
    }

    @Test
    public void aSubscriptionHandlesItsTypeAfterManyEventsOfOtherTypes() {
        var otherStreamId = "ShoppingCart-%s".formatted(UUID.randomUUID());
        var received = new CopyOnWriteArrayList<Object>();
        var subscription = eventStore.subscribe(subscriptionName(), List.of(ItemAdded.class), envelope -> {
            if (envelope.metadata().stream().streamId().equals(streamId)) received.add(envelope.message());
        });
        eventStore.append(
                otherStreamId,
                IntStream.range(0, 500)
                        .mapToObj(index -> new CartOpened(cartId))
                        .toArray());

        var appended = eventStore.append(streamId, new ItemAdded(cartId, "t-shirt"));

        subscription.whenProcessed(((AppendResult.Success) appended).lastEvent());
        assertThat(received).containsExactly(new ItemAdded(cartId, "t-shirt"));
    }

    @Test
    public void eventOfATransactionThatCommitsLastIsNotSkipped() throws SQLException {
        var store = newStore(ProjectionsDatabase.H2, Duration.ofDays(1));
        var otherStreamId = "ShoppingCart-%s".formatted(UUID.randomUUID());
        var received = new CopyOnWriteArrayList<Object>();
        store.subscribe(subscriptionName(), List.of(ItemAdded.class), envelope -> {
            var streamOfEvent = envelope.metadata().stream().streamId();
            if (streamOfEvent.equals(streamId) || streamOfEvent.equals(otherStreamId)) received.add(envelope.message());
        });

        try (var slow = dataSource.getConnection();
                var fast = dataSource.getConnection()) {
            slow.setAutoCommit(false);
            fast.setAutoCommit(false);
            store.appendIn(
                    slow, streamId, ExpectedStreamVersion.noStream(), new Object[] {new ItemAdded(cartId, "t-shirt")});
            store.appendIn(
                    fast, otherStreamId, ExpectedStreamVersion.noStream(), new Object[] {new ItemAdded(cartId, "hoodie")
                    });
            fast.commit();

            store.poll();

            assertThat(received).isEmpty();

            slow.commit();

            store.poll();

            assertThat(received).containsExactly(new ItemAdded(cartId, "t-shirt"), new ItemAdded(cartId, "hoodie"));
        }
    }

    @Test
    public void parallelAppendsToTwoStreamsBothSucceed() throws Exception {
        var otherStreamId = "ShoppingCart-%s".formatted(UUID.randomUUID());
        var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);

        try {
            var first = executor.submit(() -> {
                release.await();
                return eventStore.append(streamId, new ItemAdded(cartId, "t-shirt"));
            });
            var second = executor.submit(() -> {
                release.await();
                return eventStore.append(otherStreamId, new ItemAdded(cartId, "hoodie"));
            });
            release.countDown();

            assertThat(first.get().succeeded()).isTrue();
            assertThat(second.get().succeeded()).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void appendingThreeEventsWritesOneStreamRowAndThreeMessageRowsInOneTransaction() {
        var orderId = UUID.randomUUID();
        var orderStreamId = "Order-%s".formatted(orderId);
        var jdbc = new JdbcTemplate(dataSource);

        var result = eventStore.append(
                orderStreamId,
                new ItemAdded(cartId, "t-shirt"),
                new ItemAdded(cartId, "hoodie"),
                new ItemAdded(cartId, "socks"));

        assertThat(result.succeeded()).isTrue();
        assertThat(jdbc.queryForMap(
                        "select stream_type, stream_position from streams where stream_id = ?", orderStreamId))
                .containsEntry("stream_type", "Order")
                .containsEntry("stream_position", 2L);
        var messages = jdbc.queryForList("""
                select stream_position, message_kind, message_type, message_schema_version,
                       transaction_id::text as transaction_id, global_position
                from messages where stream_id = ? order by stream_position
                """, orderStreamId);
        assertThat(messages)
                .extracting(message -> message.get("stream_position"))
                .containsExactly(0L, 1L, 2L);
        assertThat(messages).extracting(message -> message.get("message_kind")).containsOnly("E");
        assertThat(messages).extracting(message -> message.get("message_type")).containsOnly(ItemAdded.class.getName());
        assertThat(messages)
                .extracting(message -> message.get("message_schema_version"))
                .containsOnly(1);
        assertThat(messages)
                .extracting(message -> message.get("transaction_id"))
                .containsOnly(String.valueOf(
                        ((AppendResult.Success) result).lastEvent().transactionId()));
        assertThat(messages.stream()
                        .map(message -> (Long) message.get("global_position"))
                        .toList())
                .isSorted()
                .doesNotHaveDuplicates();
    }

    @Test
    public void aFailedVersionCheckWritesNoMessageRows() {
        eventStore.append(streamId, new ItemAdded(cartId, "t-shirt"));
        var jdbc = new JdbcTemplate(dataSource);

        var result = eventStore.append(streamId, ExpectedStreamVersion.at(5), new ItemAdded(cartId, "hoodie"));

        assertThat(result.succeeded()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from messages where stream_id = ?", Long.class, streamId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select stream_position from streams where stream_id = ?", Long.class, streamId))
                .isEqualTo(0L);
    }

    @Test
    public void subscriberContinuesTheTraceOfTheStoredEvent() {
        var store = newStore(ProjectionsDatabase.H2, POLL_INTERVAL);
        var handlerSpan = new AtomicReference<io.micrometer.tracing.TraceContext>();
        store.subscribe(subscriptionName(), List.of(ItemAdded.class), envelope -> {
            if (envelope.metadata().stream().streamId().equals(streamId))
                handlerSpan.set(tracing.tracer().currentSpan().context());
        });
        var appendSpan = tracing.tracer().nextSpan().name("append").start();

        try (var _ = tracing.tracer().withSpan(appendSpan)) {
            store.append(streamId, new ItemAdded(cartId, "t-shirt"));
        } finally {
            appendSpan.end();
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> handlerSpan.get() != null);
        assertThat(handlerSpan.get().traceId()).isEqualTo(appendSpan.context().traceId());
        assertThat(handlerSpan.get().parentId()).isEqualTo(appendSpan.context().spanId());
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(tracing.finishedSpans()).anySatisfy(span -> {
                    assertThat(span.getName()).isEqualTo("handle ItemAdded");
                    assertThat(span.getTraceId()).isEqualTo(appendSpan.context().traceId());
                }));
    }

    @Test
    public void theHandlingSpanOfAFailedDeliveryShowsTheError() {
        var store = newStore(ProjectionsDatabase.H2, POLL_INTERVAL);
        var deliveries = new AtomicInteger();
        store.subscribe(subscriptionName(), List.of(ItemAdded.class), envelope -> {
            if (envelope.metadata().stream().streamId().equals(streamId) && deliveries.incrementAndGet() == 1)
                throw new TransientDataAccessResourceException("The view's database is unreachable");
        });
        var appendSpan = tracing.tracer().nextSpan().name("append").start();

        try (var _ = tracing.tracer().withSpan(appendSpan)) {
            store.append(streamId, new ItemAdded(cartId, "t-shirt"));
        } finally {
            appendSpan.end();
        }

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(tracing.finishedSpans())
                        .filteredOn(span -> span.getName().equals("handle ItemAdded"))
                        .filteredOn(span ->
                                span.getTraceId().equals(appendSpan.context().traceId()))
                        .satisfiesExactlyInAnyOrder(
                                span -> {
                                    assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
                                    assertThat(span.getEvents())
                                            .extracting(EventData::getName)
                                            .contains("exception");
                                },
                                span -> assertThat(span.getStatus().getStatusCode())
                                        .isEqualTo(StatusCode.UNSET)));
    }

    private PostgreSQLEventStore newStore(ProjectionsDatabase projections, Duration pollInterval) {
        return newStore(projections, serializer(), pollInterval);
    }

    private PostgreSQLEventStore newStore(
            ProjectionsDatabase projections, MessageSerializer serializer, Duration pollInterval) {
        var store = new PostgreSQLEventStore(
                dataSource,
                tracing.messageContext(),
                serializer,
                projections.bean(SubscriptionCheckpoints.class),
                RetryBackOff.exponential(Duration.ofMillis(100)),
                FAILED_AFTER_ATTEMPTS,
                pollInterval);
        stores.add(store);

        return store;
    }
}
