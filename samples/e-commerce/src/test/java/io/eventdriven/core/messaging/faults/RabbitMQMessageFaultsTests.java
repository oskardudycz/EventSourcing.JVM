package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageBusTests;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.rabbitmq.RabbitMQMessageBus;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQConnection;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQQueues;
import io.eventdriven.testing.messaging.rabbitmq.TestRabbitMQ;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

public class RabbitMQMessageFaultsTests extends BrokerMessageFaultsTests {
    private final RabbitMQConnection connection = TestDatabases.rabbitMQ();
    private RabbitMQQueues queues;

    @Autowired
    private ApplicationContext applicationContext;

    @BeforeEach
    void connectQueues() {
        queues = new RabbitMQQueues(connection);
    }

    @AfterEach
    void closeQueues() {
        queues.close();
    }

    @Test
    public void twoConsumersPerQueueGiveTheQueueTwoConsumersUntilTheyAreSwitchedOff() {
        assertThat(queues.consumerCount(orders)).isEqualTo(1);

        bus.consumersPerQueue(2);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(queues.consumerCount(orders)).isEqualTo(2));

        bus.consumersPerQueue(1);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(queues.consumerCount(orders)).isEqualTo(1));
    }

    @Override
    protected MessageBus createBus(
            List<MessageRoutes> routes, List<MessageChannel> channels, List<MessageQueue> queues) {
        var bus = TestRabbitMQ.busOn(
                connection, messageContext, applicationContext, MessageBusTests.serializer(), routes, channels, queues);
        bus.start();

        return bus;
    }

    @Override
    protected void dispose(MessageBus bus) {
        ((RabbitMQMessageBus) bus).close();
    }

    @Override
    protected Supplier<List<Map<String, String>>> collectHeadersPublishedTo(String channel, int count) {
        var collector = queues.collectEverythingPublishedTo(channel);

        return () -> queues.receiveAll(collector, count).stream()
                .map(message -> {
                    var headers = new TreeMap<String, String>();
                    message.getMessageProperties()
                            .getHeaders()
                            .forEach((name, value) -> headers.put(name, String.valueOf(value)));
                    var messageId = message.getMessageProperties().getMessageId();
                    if (messageId != null) headers.put("messageId", messageId);
                    return (Map<String, String>) headers;
                })
                .toList();
    }
}
