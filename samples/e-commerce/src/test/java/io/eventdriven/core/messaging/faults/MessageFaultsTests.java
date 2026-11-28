package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.testing.time.MovableClock;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
    protected final List<MessageEnvelope<Object>> handled = new CopyOnWriteArrayList<>();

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
        bus = new FaultyMessageBus(inner, faults, messageContext);
        bus.subscribe(orders, List.of(OrderPlaced.class, OrderCanceled.class), handled::add);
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

    @Test
    public void aDelayHoldsOnlyTheMatchedMessageSoALaterMessageOfAnotherCustomerIsHandledFirst() {
        faults.switchOn(new Delay(MessageMatch.of(OrderPlaced.class, customer), Duration.ofSeconds(2)));

        publishAs(customer, new OrderPlaced("delayed"));
        publishAs(otherCustomer, new OrderPlaced("on time"));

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
    public void aFaultSwitchedOffStopsHittingTheMessages() {
        var twice = new DeliverTwice(MessageMatch.of(OrderPlaced.class, customer));
        faults.switchOn(twice);
        faults.switchOff(twice);

        publishAs(customer, new OrderPlaced("order-1"));

        bus.whenCaughtUp();
        assertThat(handledMessages()).containsExactly(new OrderPlaced("order-1"));
    }

    protected void publishAs(String customerId, Object message) {
        try (var _ = messageContext.forCustomer(customerId)) {
            bus.publish(List.of(message));
        }
    }

    private List<Object> handledMessages() {
        return handled.stream().map(MessageEnvelope::message).toList();
    }
}
