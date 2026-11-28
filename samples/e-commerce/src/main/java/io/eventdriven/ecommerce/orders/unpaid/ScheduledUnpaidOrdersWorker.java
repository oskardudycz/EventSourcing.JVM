package io.eventdriven.ecommerce.orders.unpaid;

import java.time.OffsetDateTime;
import java.util.function.Supplier;
import org.springframework.scheduling.annotation.Scheduled;

public class ScheduledUnpaidOrdersWorker {
    private final UnpaidOrdersWorker worker;
    private final Supplier<OffsetDateTime> now;

    public ScheduledUnpaidOrdersWorker(UnpaidOrdersWorker worker, Supplier<OffsetDateTime> now) {
        this.worker = worker;
        this.now = now;
    }

    @Scheduled(fixedRateString = "${workers.interval}")
    public void handleAll() {
        worker.handle(now.get());
    }
}
