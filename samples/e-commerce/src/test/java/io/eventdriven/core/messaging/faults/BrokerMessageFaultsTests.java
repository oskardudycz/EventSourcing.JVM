package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.MessageBusTests.OrderPlaced;
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.core.messaging.faults.MessageFaults.SlowHandling;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

public abstract class BrokerMessageFaultsTests extends MessageFaultsTests {
    protected abstract Supplier<List<Map<String, String>>> collectHeadersPublishedTo(String channel, int count);

    @Test
    public void removingTheTraceContextKeepsTheBaggageTheMessageIdAndTheCorrelationAndCausationIds() {
        faults.switchOn(new RemoveTraceContext(MessageMatch.of(OrderPlaced.class, customer)));
        var published = collectHeadersPublishedTo(orders, 2);

        publishAs(otherCustomer, new OrderPlaced("order-1"));
        publishAs(customer, new OrderPlaced("order-2"));

        var headers = published.get();
        var normal = headers.stream()
                .filter(message -> otherCustomer.equals(message.get("customerId")))
                .findFirst()
                .orElseThrow();
        var withoutTraceContext = headers.stream()
                .filter(message -> customer.equals(message.get("customerId")))
                .findFirst()
                .orElseThrow();

        assertThat(normal).containsKey("traceparent");
        assertThat(withoutTraceContext).doesNotContainKeys("traceparent", "tracestate");
        assertThat(withoutTraceContext.keySet()).containsAll(namesBesidesTheTraceContext(normal));
        assertThat(withoutTraceContext)
                .containsKeys("baggage", "messageId", "correlationId", "causationId")
                .doesNotContainEntry("messageId", normal.get("messageId"));
    }

    @Test
    public void aSlowHandlingHoldsTheMessagesBehindTheMatchedOneInTheQueueUntilTheClockReachesItsTime() {
        faults.switchOn(new SlowHandling(MessageMatch.of(OrderPlaced.class, customer), slowBy));

        publishAs(customer, new OrderPlaced("matched"));
        publishAs(otherCustomer, new OrderPlaced("behind"));
        await().atMost(Duration.ofSeconds(30)).until(() -> bus.heldHandlers() == 1);
        bus.whenCaughtUp();

        assertThat(handledMessages()).isEmpty();

        clock.moveBy(slowBy);
        holds.clockMoved();
        bus.whenCaughtUp();

        assertThat(handledMessages()).containsExactly(new OrderPlaced("matched"), new OrderPlaced("behind"));
    }

    private static List<String> namesBesidesTheTraceContext(Map<String, String> headers) {
        var names = new HashMap<>(headers);
        names.remove("traceparent");
        names.remove("tracestate");

        return List.copyOf(names.keySet());
    }
}
