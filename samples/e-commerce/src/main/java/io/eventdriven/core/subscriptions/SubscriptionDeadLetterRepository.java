package io.eventdriven.core.subscriptions;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionDeadLetterRepository extends JpaRepository<SubscriptionDeadLetter, UUID> {
    List<SubscriptionDeadLetter> findBySubscriptionNameOrderByDeadLetteredAt(String subscriptionName);
}
