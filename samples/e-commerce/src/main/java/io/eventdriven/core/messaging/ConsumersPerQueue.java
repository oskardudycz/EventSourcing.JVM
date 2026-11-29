package io.eventdriven.core.messaging;

/**
 * A bus that can run more than one consumer for each of its queues.
 */
public interface ConsumersPerQueue {
    int consumersPerQueue();

    void consumersPerQueue(int count);

    default boolean supportsMoreThanOne() {
        return true;
    }
}
