package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageBusTests.OrderPlaced;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.core.messaging.inmemory.InMemoryMessageBus;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public class InMemoryMessageFaultsTests extends MessageFaultsTests {
    @Autowired
    private Tracer tracer;

    @Override
    protected MessageBus createBus(
            List<MessageRoutes> routes, List<MessageChannel> channels, List<MessageQueue> queues) {
        return new InMemoryMessageBus(messageContext, routes, channels, queues);
    }

    @Override
    protected void dispose(MessageBus bus) {}

    @Test
    public void removingTheTraceContextStartsANewTraceThatKeepsTheCorrelationAndTheCustomer() {
        faults.switchOn(new RemoveTraceContext(MessageMatch.of(OrderPlaced.class, customer)));
        var publisher = tracer.nextSpan().name("publisher").start();

        try (var _ = tracer.withSpan(publisher);
                var _ = messageContext.handling(
                        UUID.randomUUID().toString(), UUID.randomUUID().toString())) {
            publishAs(otherCustomer, new OrderPlaced("order-1"));
            publishAs(customer, new OrderPlaced("order-2"));
        } finally {
            publisher.end();
        }

        assertThat(handled).hasSize(2);
        assertThat(handled.getFirst().metadata().traceId())
                .isEqualTo(publisher.context().traceId());
        assertThat(handled.getLast().metadata().traceId()).isNull();
        assertThat(handled.getLast().metadata().customerId()).isEqualTo(customer);
        assertThat(handled.getLast().metadata().correlationId())
                .isEqualTo(handled.getFirst().metadata().correlationId());
    }
}
