package io.eventdriven.ecommerce.payments.authorization;

import java.time.OffsetDateTime;
import java.util.function.Supplier;
import org.springframework.scheduling.annotation.Scheduled;

public class ScheduledAuthorizationExpiryWorker {
    private final AuthorizationExpiryWorker worker;
    private final Supplier<OffsetDateTime> now;

    public ScheduledAuthorizationExpiryWorker(AuthorizationExpiryWorker worker, Supplier<OffsetDateTime> now) {
        this.worker = worker;
        this.now = now;
    }

    @Scheduled(fixedRateString = "${workers.interval}")
    public void handleAll() {
        worker.handle(now.get());
    }
}
