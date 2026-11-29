package io.eventdriven.ecommerce;

import io.eventdriven.core.processing.CatchingUp;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.ecommerce.orders.unpaid.ScheduledUnpaidOrdersWorker;
import io.eventdriven.ecommerce.payments.authorization.ScheduledAuthorizationExpiryWorker;
import io.eventdriven.ecommerce.payments.authorization.ScheduledPaymentTimeoutWorker;
import io.eventdriven.ecommerce.shoppingcarts.pricing.ChangeablePrices;
import io.eventdriven.testing.time.MovableClock;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class OutsideWorld {
    @Bean
    @Primary
    MovableClock movableClock() {
        return new MovableClock();
    }

    @Bean
    @Primary
    ChangeablePrices changeablePrices() {
        return new ChangeablePrices();
    }

    @Bean
    Time time(
            MovableClock clock,
            ClockHolds holds,
            ScheduledPaymentTimeoutWorker paymentTimeoutWorker,
            ScheduledAuthorizationExpiryWorker authorizationExpiryWorker,
            ScheduledUnpaidOrdersWorker unpaidOrdersWorker,
            List<CatchingUp> catchingUp) {
        return new Time(clock, holds, paymentTimeoutWorker, authorizationExpiryWorker, unpaidOrdersWorker, catchingUp);
    }
}
