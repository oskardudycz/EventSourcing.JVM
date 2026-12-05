package io.eventdriven.core.projections;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

/**
 * Reads a view that may not have caught up yet with a write the caller just made. It reads again with a growing,
 * jittered delay until the view has the document or the deadline passes, so the caller does not have to retry.
 * See <a href="https://event-driven.io/en/long_polling_and_eventual_consistency/">Long-polling, how to make our async
 * API synchronous</a>.
 */
public final class LongPolling {
    private static final Duration DELAY = Duration.ofMillis(10);
    private static final Duration MAX_DELAY = Duration.ofMillis(50);

    private LongPolling() {}

    public static <Document> Optional<Document> retryIfNotFound(Supplier<Optional<Document>> find, Duration deadline) {
        return retryUntil(find, document -> true, deadline);
    }

    /**
     * Reads until the view has a document that is ready, or the deadline passes. Then it returns the last document it
     * read, ready or not, so the caller can tell a view that is behind from a document that doesn't exist.
     */
    @SuppressWarnings("unchecked")
    public static <Document> Optional<Document> retryUntil(
            Supplier<Optional<Document>> find, Predicate<Document> isReady, Duration deadline) {
        var giveUpAt = System.nanoTime() + deadline.toNanos();
        var reads = new RetryTemplate(RetryPolicy.builder()
                .predicate(failure -> failure instanceof NotReady && System.nanoTime() < giveUpAt)
                .maxRetries(Long.MAX_VALUE)
                .delay(DELAY)
                .multiplier(2)
                .maxDelay(MAX_DELAY)
                .jitter(DELAY)
                .build());

        try {
            return reads.invoke(() -> {
                var found = find.get();
                if (found.filter(isReady).isEmpty()) throw new NotReady(found);
                return found;
            });
        } catch (NotReady notReady) {
            return (Optional<Document>) notReady.found;
        }
    }

    private static final class NotReady extends RuntimeException {
        private final Optional<?> found;

        NotReady(Optional<?> found) {
            super(null, null, false, false);
            this.found = found;
        }
    }
}
