package io.eventdriven.ecommerce.payments.authorization;

import java.time.OffsetDateTime;
import java.util.function.Supplier;
import org.springframework.scheduling.annotation.Scheduled;

public class ScheduledPaymentTimeoutWorker {
    private final PaymentTimeoutWorker worker;
    private final Supplier<OffsetDateTime> now;

    public ScheduledPaymentTimeoutWorker(PaymentTimeoutWorker worker, Supplier<OffsetDateTime> now) {
        this.worker = worker;
        this.now = now;
    }

    @Scheduled(fixedRateString = "${workers.interval}")
    public void handleAll() {
        worker.handle(now.get());
    }
}
