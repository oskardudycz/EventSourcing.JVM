package io.eventdriven.ecommerce;

import io.eventdriven.core.processing.CatchingUp;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.ecommerce.orders.unpaid.ScheduledUnpaidOrdersWorker;
import io.eventdriven.ecommerce.payments.authorization.ScheduledAuthorizationExpiryWorker;
import io.eventdriven.ecommerce.payments.authorization.ScheduledPaymentTimeoutWorker;
import io.eventdriven.testing.api.ApiE2ESpecification.TestAction;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import io.eventdriven.testing.time.MovableClock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

public class Time {
    private final MovableClock clock;
    private final ClockHolds holds;
    private final ScheduledPaymentTimeoutWorker paymentTimeoutWorker;
    private final ScheduledAuthorizationExpiryWorker authorizationExpiryWorker;
    private final ScheduledUnpaidOrdersWorker unpaidOrdersWorker;
    private final List<CatchingUp> catchingUp;

    public Time(
            MovableClock clock,
            ClockHolds holds,
            ScheduledPaymentTimeoutWorker paymentTimeoutWorker,
            ScheduledAuthorizationExpiryWorker authorizationExpiryWorker,
            ScheduledUnpaidOrdersWorker unpaidOrdersWorker,
            List<CatchingUp> catchingUp) {
        this.clock = clock;
        this.holds = holds;
        this.paymentTimeoutWorker = paymentTimeoutWorker;
        this.authorizationExpiryWorker = authorizationExpiryWorker;
        this.unpaidOrdersWorker = unpaidOrdersWorker;
        this.catchingUp = catchingUp;
    }

    public OffsetDateTime now() {
        return clock.get();
    }

    public TestStep passes(Duration duration) {
        return (TestAction) () -> moveBy(duration);
    }

    public TestStep passesUntilNothingIsHeld(Duration eachHold) {
        return (TestAction) () -> {
            for (var round = 0; round < 20; round++) {
                catchingUp.forEach(each -> each.whenCaughtUp(Duration.ofSeconds(30)));
                if (holds.held() == 0) return;
                moveBy(eachHold);
            }
        };
    }

    public void moveBy(Duration duration) {
        clock.moveBy(duration);
        holds.clockMoved();
        paymentTimeoutWorker.handleAll();
        authorizationExpiryWorker.handleAll();
        unpaidOrdersWorker.handleAll();
    }
}
