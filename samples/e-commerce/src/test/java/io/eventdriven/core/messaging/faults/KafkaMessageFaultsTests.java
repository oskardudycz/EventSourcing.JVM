package io.eventdriven.core.messaging.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageBusTests;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.kafka.KafkaMessageBus;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import io.eventdriven.testing.messaging.kafka.TestKafka;
import io.micrometer.observation.ObservationRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public class KafkaMessageFaultsTests extends BrokerMessageFaultsTests {
    private final String bootstrapServers = TestDatabases.kafkaBootstrapServers();

    @Autowired
    private ObservationRegistry observations;

    @Override
    protected MessageBus createBus(
            List<MessageRoutes> routes, List<MessageChannel> channels, List<MessageQueue> queues) {
        var bus = KafkaMessageBus.connectingTo(
                bootstrapServers,
                messageContext,
                observations,
                MessageBusTests.serializer(),
                TestKafka.PUBLISH_TIMEOUT,
                TestKafka.failureHandling(bootstrapServers, observations),
                routes,
                channels,
                queues);
        bus.start();

        return bus;
    }

    @Test
    public void twoConsumersPerQueueGiveTheQueuesGroupTwoMembersUntilTheyAreSwitchedOff() {
        assertThat(KafkaTopics.membersOf(bootstrapServers, orders)).isEqualTo(1);

        bus.consumersPerQueue(2);
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(KafkaTopics.membersOf(bootstrapServers, orders))
                        .isEqualTo(2));

        bus.consumersPerQueue(1);
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(KafkaTopics.membersOf(bootstrapServers, orders))
                        .isEqualTo(1));
    }

    @Override
    protected void dispose(MessageBus bus) {
        ((KafkaMessageBus) bus).close();
        KafkaTopics.deleteContaining(bootstrapServers, id);
    }

    @Override
    protected Supplier<List<Map<String, String>>> collectHeadersPublishedTo(String channel, int count) {
        return () -> {
            await().atMost(Duration.ofSeconds(30))
                    .until(() ->
                            KafkaTopics.recordsOf(bootstrapServers, channel).size() >= count);

            return KafkaTopics.recordsOf(bootstrapServers, channel).stream()
                    .map(record -> {
                        var headers = new TreeMap<String, String>();
                        record.headers()
                                .forEach(header ->
                                        headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8)));
                        return (Map<String, String>) headers;
                    })
                    .toList();
        };
    }
}
