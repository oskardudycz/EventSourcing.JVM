package io.eventdriven.core.documentation;

import io.eventdriven.core.messaging.MessageQueue;
import io.github.springwolf.asyncapi.v3.model.AsyncAPI;
import io.github.springwolf.core.asyncapi.AsyncApiCustomizer;
import java.util.List;

// AsyncAPI has nowhere to say which channel a queue reads and with which pattern: the AMQP binding
// has no binding key, and Kafka has no such binding. So the queue's channel says it in its description.
public class QueueBindingDescriptions implements AsyncApiCustomizer {
    private final List<MessageQueue> queues;

    public QueueBindingDescriptions(List<MessageQueue> queues) {
        this.queues = queues;
    }

    @Override
    public void customize(AsyncAPI asyncApi) {
        for (var channel : asyncApi.getChannels().values())
            for (var queue : queues)
                if (queue.name().equals(channel.getAddress())
                        && !queue.channel().equals(queue.name()))
                    channel.setDescription(
                            "Bound to `%s` with `%s`.".formatted(queue.channel(), queue.routingPattern()));
    }
}
