package io.eventdriven.testing.messaging.kafka;

import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.SendResult;

public class RefusingSendsKafkaTemplate extends KafkaTemplate<String, byte[]> {
    private volatile boolean refusing = true;

    public RefusingSendsKafkaTemplate(ProducerFactory<String, byte[]> producerFactory) {
        super(producerFactory);
    }

    public void acceptSends() {
        refusing = false;
    }

    @Override
    public CompletableFuture<SendResult<String, byte[]>> send(ProducerRecord<String, byte[]> record) {
        if (refusing) return CompletableFuture.failedFuture(new KafkaException("The broker refuses every send"));

        return super.send(record);
    }
}
