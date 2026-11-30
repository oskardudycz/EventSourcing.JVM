package io.eventdriven.core.subscriptions;

import io.eventdriven.core.eventstore.Checkpoint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public class SubscriptionCheckpoints {
    /** An event a subscription set aside because handling it failed for good, with the reason. */
    public record DeadLetter(
            Checkpoint checkpoint,
            String streamId,
            String messageId,
            String messageType,
            String reason,
            Instant deadLetteredAt) {}

    private final SubscriptionCheckpointRepository repository;
    private final SubscriptionDeadLetterRepository deadLetters;
    private final TransactionTemplate transaction;

    public SubscriptionCheckpoints(
            SubscriptionCheckpointRepository repository,
            SubscriptionDeadLetterRepository deadLetters,
            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.deadLetters = deadLetters;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public Optional<Checkpoint> lastProcessed(String subscriptionName) {
        return repository.findById(subscriptionName).map(SubscriptionCheckpoint::checkpoint);
    }

    public OptionalLong lastProcessedPosition(String subscriptionName) {
        return lastProcessed(subscriptionName)
                .map(checkpoint -> OptionalLong.of(checkpoint.position()))
                .orElseGet(OptionalLong::empty);
    }

    public void handle(String subscriptionName, long position, Runnable work) {
        handle(subscriptionName, 0, position, work);
    }

    public void handle(String subscriptionName, long transactionId, long position, Runnable work) {
        var next = new Checkpoint(transactionId, position);

        transaction.executeWithoutResult(status -> {
            work.run();

            var stored = repository.findById(subscriptionName);

            if (stored.isPresent() && stored.get().isAtOrPast(next)) {
                status.setRollbackOnly();
                return;
            }

            var checkpoint = stored.orElseGet(() -> new SubscriptionCheckpoint(subscriptionName));
            checkpoint.moveTo(next);
            repository.save(checkpoint);
        });
    }

    /** Sets the event at the checkpoint aside with the reason it failed, and moves the checkpoint past it. */
    public void deadLetter(
            String subscriptionName,
            Checkpoint checkpoint,
            String streamId,
            String messageId,
            String messageType,
            Throwable cause) {
        transaction.executeWithoutResult(status -> {
            deadLetters.save(new SubscriptionDeadLetter(
                    subscriptionName, checkpoint, streamId, messageId, messageType, reasonOf(cause), Instant.now()));

            var stored = repository.findById(subscriptionName);
            if (stored.isPresent() && stored.get().isAtOrPast(checkpoint)) return;

            var moved = stored.orElseGet(() -> new SubscriptionCheckpoint(subscriptionName));
            moved.moveTo(checkpoint);
            repository.save(moved);
        });
    }

    public List<DeadLetter> deadLetters(String subscriptionName) {
        return deadLetters.findBySubscriptionNameOrderByDeadLetteredAt(subscriptionName).stream()
                .map(SubscriptionDeadLetter::toDeadLetter)
                .toList();
    }

    private static String reasonOf(Throwable cause) {
        var root = cause;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();

        return "%s: %s".formatted(root.getClass().getName(), root.getMessage());
    }
}
