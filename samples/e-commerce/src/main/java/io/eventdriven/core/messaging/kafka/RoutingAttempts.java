package io.eventdriven.core.messaging.kafka;

import io.eventdriven.core.processing.CatchingUp.Failed;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RoutingAttempts {
    private static final Logger logger = LoggerFactory.getLogger(RoutingAttempts.class);

    private record Failing(long offset, int attempts, Throwable cause) {}

    private final String name;
    private final int failedAfterAttempts;
    private final Map<TopicPartition, Failing> failing = new HashMap<>();
    private long failedAttempts;

    RoutingAttempts(String name, int failedAfterAttempts) {
        if (failedAfterAttempts < 1)
            throw new IllegalArgumentException(
                    "Routing container '%s' needs at least one attempt before it is failed".formatted(name));

        this.name = name;
        this.failedAfterAttempts = failedAfterAttempts;
    }

    synchronized void failed(ConsumerRecord<?, ?> record, Throwable cause) {
        var partition = partitionOf(record);
        var current = failing.get(partition);
        var attempts = current != null && current.offset() == record.offset() ? current.attempts() + 1 : 1;
        failing.put(partition, new Failing(record.offset(), attempts, cause));
        failedAttempts++;

        if (attempts == failedAfterAttempts)
            logger.error(
                    "Routing container '{}' is failed on the message at {} after {} attempts; it keeps retrying it",
                    name,
                    positionOf(partition, record.offset()),
                    attempts,
                    cause);
    }

    synchronized void routed(ConsumerRecord<?, ?> record) {
        var partition = partitionOf(record);
        var current = failing.get(partition);

        if (current == null || current.offset() > record.offset()) return;

        failing.remove(partition);
        if (current.attempts() >= failedAfterAttempts)
            logger.info(
                    "Routing container '{}' routed the message at {} and is no longer failed",
                    name,
                    positionOf(partition, current.offset()));
    }

    synchronized boolean isFailed() {
        return failing.values().stream().anyMatch(each -> each.attempts() >= failedAfterAttempts);
    }

    synchronized long failedAttempts() {
        return failedAttempts;
    }

    synchronized List<Failed> failuresAfter(long failedAttemptsBefore) {
        if (failedAttempts - failedAttemptsBefore < failedAfterAttempts) return List.of();

        return failing.entrySet().stream()
                .filter(entry -> entry.getValue().attempts() >= failedAfterAttempts)
                .map(entry -> new Failed(
                        name,
                        positionOf(entry.getKey(), entry.getValue().offset()),
                        entry.getValue().cause()))
                .toList();
    }

    private static TopicPartition partitionOf(ConsumerRecord<?, ?> record) {
        return new TopicPartition(record.topic(), record.partition());
    }

    private static String positionOf(TopicPartition partition, long offset) {
        return "%s@%d".formatted(partition, offset);
    }
}
