package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageBusTests.OrderCanceled;
import io.eventdriven.core.messaging.MessageBusTests.OrderMessage;
import io.eventdriven.core.messaging.MessageBusTests.OrderPlaced;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.faults.MessageFaults.Delay;
import io.eventdriven.core.messaging.faults.MessageFaults.DeliverTwice;
import io.eventdriven.core.messaging.faults.MessageFaults.FailEveryPublish;
import io.eventdriven.core.messaging.faults.MessageFaults.Fault;
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.core.messaging.faults.MessageFaults.SlowHandling;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.testing.time.MovableClock;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("in-memory")
@AutoConfigureTracing
public abstract class MessageFaultsTests {
    protected static final String KEY = "ecommerce.order.1";

    protected final String id = UUID.randomUUID().toString().substring(0, 8);
    protected final String orders = "orders-" + id;
    protected final String customer = UUID.randomUUID().toString();
    protected final String otherCustomer = UUID.randomUUID().toString();
    protected final MovableClock clock = new MovableClock();
    protected final MessageFaults faults = new MessageFaults(clock);
    protected final ClockHolds holds = new ClockHolds(clock);
    protected final List<MessageEnvelope<Object>> handled = new CopyOnWriteArrayList<>();
    protected static final Duration slowBy = Duration.ofMillis(100);

    @Autowired
    protected MessageContext messageContext;

    private MessageBus inner;
    protected FaultyMessageBus bus;

    protected abstract MessageBus createBus(
            List<MessageRoutes> routes, List<MessageChannel> channels, List<MessageQueue> queues);

    protected abstract void dispose(MessageBus bus) throws Exception;

    @BeforeEach
    void createTheBus() {
        inner = createBus(
                List.of(new MessageRoutes()
                        .routeTarget(OrderMessage.class, message -> orders)
                        .routeKey(OrderMessage.class, message -> KEY)),
                List.of(new MessageChannel(orders)),
                List.of(new MessageQueue(orders, orders, "#")));
        bus = new FaultyMessageBus(inner, faults, messageContext, holds);
        bus.subscribe(orders, List.of(OrderPlaced.class, OrderCanceled.class), envelope -> {
            handled.add(envelope);
        });
    }

    @AfterEach
    void disposeTheBus() throws Exception {
        dispose(inner);
    }

    @Test
    public void aFaultHitsOnlyTheMessagesOfItsTypeAndItsCustomer() {
        faults.switchOn(new DeliverTwice(MessageMatch.of(OrderPlaced.class, customer)));

        publishAs(customer, new OrderCanceled("order-1"));
        publishAs(otherCustomer, new OrderPlaced("order-2"));
        publishAs(customer, new OrderPlaced("order-3"));

        bus.whenCaughtUp();
        assertThat(handledMessages())
                .containsExactlyInAnyOrder(
                        new OrderCanceled("order-1"),
                        new OrderPlaced("order-2"),
                        new OrderPlaced("order-3"),
                        new OrderPlaced("order-3"));
    }

    @Test
    public void deliveringTwiceGivesTwoDeliveriesWithOneMessageId() {
        faults.switchOn(new DeliverTwice(MessageMatch.of(OrderPlaced.class, customer)));

        try (var _ = messageContext.handling(
                UUID.randomUUID().toString(), UUID.randomUUID().toString())) {
            publishAs(customer, new OrderPlaced("order-1"));
        }

        bus.whenCaughtUp();
        assertThat(handled).hasSize(2);
        assertThat(handled.getFirst().metadata().messageId())
                .isEqualTo(handled.getLast().metadata().messageId());
    }

    @ParameterizedTest
    @MethodSource("faultsOnOneMessage")
    public void aFaultOnOneMessageOfABatchKeepsEveryMessagesId(Function<MessageMatch, Fault> fault) {
        var handledMessageId = UUID.randomUUID().toString();
        List<Object> batch =
                List.of(new OrderPlaced("order-1"), new OrderCanceled("order-1"), new OrderPlaced("order-2"));
        var hitting = fault.apply(MessageMatch.of(OrderCanceled.class, customer));

        faults.switchOn(hitting);
        publishWhileHandling(handledMessageId, batch);
        var idsWithTheFault = messageIdsOfHandled();
        handled.clear();
        faults.switchOff(hitting);
        publishWhileHandling(handledMessageId, batch);

        assertThat(idsWithTheFault).isEqualTo(messageIdsOfHandled());
        assertThat(idsWithTheFault.values()).doesNotHaveDuplicates();
    }

    static Stream<Named<Function<MessageMatch, Fault>>> faultsOnOneMessage() {
        return Stream.of(
                Named.<Function<MessageMatch, Fault>>of("DeliverTwice", DeliverTwice::new),
                Named.<Function<MessageMatch, Fault>>of("RemoveTraceContext", RemoveTraceContext::new));
    }

    private void publishWhileHandling(String handledMessageId, List<Object> messages) {
        try (var _ = messageContext.handling(handledMessageId, UUID.randomUUID().toString());
                var _ = messageContext.forCustomer(customer)) {
            bus.publish(messages);
        }
        bus.whenCaughtUp();
    }

    private Map<Object, String> messageIdsOfHandled() {
        return handled.stream()
                .collect(Collectors.toMap(
                        MessageEnvelope::message,
                        envelope -> envelope.metadata().messageId(),
                        (first, second) -> first.equals(second) ? first : first + " and " + second));
    }

    @Test
    public void aDelayHoldsOnlyTheMatchedMessageUntilTheClockReachesItsTime() {
        faults.switchOn(new Delay(MessageMatch.of(OrderPlaced.class, customer), slowBy));

        publishAs(customer, new OrderPlaced("delayed"));
        publishAs(otherCustomer, new OrderPlaced("on time"));
        bus.whenCaughtUp();

        assertThat(handledMessages()).containsExactly(new OrderPlaced("on time"));

        clock.moveBy(slowBy);
        holds.clockMoved();
        bus.whenCaughtUp();

        assertThat(handledMessages()).containsExactly(new OrderPlaced("on time"), new OrderPlaced("delayed"));
        assertThat(handled.getLast().metadata().customerId()).isEqualTo(customer);
    }

    @Test
    public void failingEveryPublishForATimeFailsThePublishesUntilTheTimeEnds() {
        faults.switchOn(new FailEveryPublish(MessageMatch.everyMessage(), Duration.ofMinutes(3)));

        assertThatThrownBy(() -> publishAs(otherCustomer, new OrderPlaced("order-1")))
                .isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(ConnectException.class);

        clock.moveBy(Duration.ofMinutes(3));
        publishAs(otherCustomer, new OrderPlaced("order-2"));

        bus.whenCaughtUp();
        assertThat(handledMessages()).containsExactly(new OrderPlaced("order-2"));
    }

    @Test
    public void aSlowHandlingHoldsOnlyTheMatchedMessageUntilTheClockReachesItsTime() {
        faults.switchOn(new SlowHandling(MessageMatch.of(OrderPlaced.class, customer), slowBy));

        publishAs(otherCustomer, new OrderPlaced("not matched"));
        bus.whenCaughtUp();
        var matched = publishingAsync(customer, new OrderPlaced("matched"));
        await().atMost(Duration.ofSeconds(30)).until(() -> bus.heldHandlers() == 1);

        assertThat(handledMessages()).containsExactly(new OrderPlaced("not matched"));

        clock.moveBy(slowBy);
        holds.clockMoved();
        matched.join();
        bus.whenCaughtUp();

        assertThat(handledMessages()).containsExactly(new OrderPlaced("not matched"), new OrderPlaced("matched"));
        assertThat(bus.heldHandlers()).isZero();
    }

    @Test
    public void aSlowHandlingSwitchedOffStopsHoldingTheMessages() {
        var slow = new SlowHandling(MessageMatch.of(OrderPlaced.class, customer), slowBy);
        faults.switchOn(slow);
        faults.switchOff(slow);

        publishAs(customer, new OrderPlaced("free"));
        bus.whenCaughtUp();

        assertThat(handledMessages()).containsExactly(new OrderPlaced("free"));
    }

    @Test
    public void aFaultSwitchedOffStopsHittingTheMessages() {
        var twice = new DeliverTwice(MessageMatch.of(OrderPlaced.class, customer));
        faults.switchOn(twice);
        faults.switchOff(twice);

        publishAs(customer, new OrderPlaced("order-1"));

        bus.whenCaughtUp();
        assertThat(handledMessages()).containsExactly(new OrderPlaced("order-1"));
    }

    protected CompletableFuture<Void> publishingAsync(String customerId, Object message) {
        return CompletableFuture.runAsync(() -> publishAs(customerId, message));
    }

    protected void publishAs(String customerId, Object message) {
        try (var _ = messageContext.forCustomer(customerId)) {
            bus.publish(List.of(message));
        }
    }

    protected List<Object> handledMessages() {
        return handled.stream().map(MessageEnvelope::message).toList();
    }
}
