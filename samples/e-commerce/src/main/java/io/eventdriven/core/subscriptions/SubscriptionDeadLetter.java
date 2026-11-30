package io.eventdriven.core.subscriptions;

import io.eventdriven.core.eventstore.Checkpoint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "subscription_dead_letters")
public class SubscriptionDeadLetter {
    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "subscription_name", nullable = false)
    private String subscriptionName;

    @Column(name = "transaction_id", nullable = false)
    private long transactionId;

    @Column(name = "global_position", nullable = false)
    private long globalPosition;

    @Column(name = "stream_id", nullable = false)
    private String streamId;

    @Column(name = "message_id", nullable = false)
    private String messageId;

    @Column(name = "message_type", nullable = false, length = 1000)
    private String messageType;

    @Column(name = "reason", nullable = false, columnDefinition = "text")
    private String reason;

    @Column(name = "dead_lettered_at", nullable = false)
    private Instant deadLetteredAt;

    protected SubscriptionDeadLetter() {}

    SubscriptionDeadLetter(
            String subscriptionName,
            Checkpoint checkpoint,
            String streamId,
            String messageId,
            String messageType,
            String reason,
            Instant deadLetteredAt) {
        this.subscriptionName = subscriptionName;
        this.transactionId = checkpoint.transactionId();
        this.globalPosition = checkpoint.position();
        this.streamId = streamId;
        this.messageId = messageId;
        this.messageType = messageType;
        this.reason = reason;
        this.deadLetteredAt = deadLetteredAt;
    }

    SubscriptionCheckpoints.DeadLetter toDeadLetter() {
        return new SubscriptionCheckpoints.DeadLetter(
                new Checkpoint(transactionId, globalPosition),
                streamId,
                messageId,
                messageType,
                reason,
                deadLetteredAt);
    }
}
