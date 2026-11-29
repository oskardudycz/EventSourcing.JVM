package io.eventdriven.core.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

public class RoutingAttemptsTests {
    private static final int failedAfterAttempts = 3;

    private final RoutingAttempts attempts = new RoutingAttempts("orders-responses-routing", failedAfterAttempts);
    private final ConsumerRecord<String, String> record =
            new ConsumerRecord<>("responses", 0, 7L, "ecommerce.order.9", "OrderPlaced");
    private final RuntimeException refused = new IllegalStateException("The broker refuses every send");

    @Test
    public void aRoutingConsumerFailingTheConfiguredAttemptsIsFailed() {
        var before = attempts.failedAttempts();

        failTimes(failedAfterAttempts);

        assertThat(attempts.failuresAfter(before)).singleElement().satisfies(failure -> {
            assertThat(failure.name()).isEqualTo("orders-responses-routing");
            assertThat(failure.position()).isEqualTo("responses-0@7");
            assertThat(failure.cause()).isSameAs(refused);
        });
    }

    @Test
    public void aFailedRoutingConsumerFailingFewerThanTheConfiguredAttemptsDuringAWaitIsNotReportedAgain() {
        failTimes(failedAfterAttempts);
        var before = attempts.failedAttempts();

        failTimes(failedAfterAttempts - 1);

        assertThat(attempts.failuresAfter(before)).isEmpty();
    }

    @Test
    public void aFailedRoutingConsumerFailingTheConfiguredAttemptsAgainDuringAWaitIsReportedAgain() {
        failTimes(failedAfterAttempts);
        var before = attempts.failedAttempts();

        failTimes(failedAfterAttempts);

        assertThat(attempts.failuresAfter(before)).hasSize(1);
    }

    private void failTimes(int times) {
        for (var attempt = 0; attempt < times; attempt++) attempts.failed(record, refused);
    }
}
