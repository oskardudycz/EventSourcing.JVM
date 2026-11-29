package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.postgresql.PostgreSQLEventStore;
import io.eventdriven.core.time.ClockHolds;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

public class SequenceGaps {
    private static final Duration every = Duration.ofMinutes(1);

    private final BooleanSupplier on;
    private final ClockHolds clock;
    private final String url;
    private final String username;
    private final String password;
    private OffsetDateTime next;

    public SequenceGaps(BooleanSupplier on, ClockHolds clock, String url, String username, String password) {
        this.on = on;
        this.clock = clock;
        this.url = url;
        this.username = username;
        this.password = password;
        this.next = clock.now().plus(every);
        clock.onClockMoved(this::handleAll);
    }

    @Scheduled(fixedRateString = "${workers.interval}")
    public synchronized void handleAll() {
        if (!on.getAsBoolean()) {
            next = clock.now().plus(every);
            return;
        }
        if (clock.now().isBefore(next)) return;

        PostgreSQLEventStore.rollBackAppends(
                url,
                username,
                password,
                (int) Duration.between(next, clock.now()).dividedBy(every) + 1);
        next = clock.now().plus(every);
    }
}
