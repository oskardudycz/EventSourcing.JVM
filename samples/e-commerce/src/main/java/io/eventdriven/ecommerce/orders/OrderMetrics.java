package io.eventdriven.ecommerce.orders;

import io.eventdriven.core.commands.CommandHandlingMetrics;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderCompleted;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderConfirmed;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPackageSent;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPaymentCaptured;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPlaced;
import io.eventdriven.ecommerce.orders.pending.PendingOrders;
import io.eventdriven.ecommerce.orders.unpaid.OrdersAwaitingPayment;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

/**
 * The business metrics of the orders: the revenue, how long an order takes to be paid, sent and completed, and how
 * many orders are still running or wait for the customer to pay again. The orders' command handler records them when
 * it appends the order's events.
 */
public class OrderMetrics implements CommandHandlingMetrics<OrderEvent> {
    private static final String STAGE = "ecommerce.order.stage";

    private final DistributionSummary revenue;
    private final Timer paid;
    private final Timer sent;
    private final Timer completed;

    public OrderMetrics(
            MeterRegistry meters, PendingOrders pendingOrders, OrdersAwaitingPayment ordersAwaitingPayment) {
        this.revenue = DistributionSummary.builder("ecommerce.order.revenue")
                .description("The amounts charged for completed orders")
                .baseUnit("dollars")
                .register(meters);
        this.paid = leadTime(meters, "paid");
        this.sent = leadTime(meters, "sent");
        this.completed = leadTime(meters, "completed");

        Gauge.builder("ecommerce.orders.in.progress", pendingOrders, PendingOrders::count)
                .description("Orders placed and not yet completed, canceled or closed unpaid")
                .register(meters);
        Gauge.builder("ecommerce.orders.awaiting.payment", ordersAwaitingPayment, OrdersAwaitingPayment::count)
                .description("Orders whose payment failed and that wait for the customer to pay again")
                .register(meters);
    }

    @Override
    public void appended(String streamId, List<OrderEvent> pastEvents, List<OrderEvent> appendedEvents) {
        for (var event : appendedEvents) {
            switch (event) {
                case OrderConfirmed confirmed ->
                    paid.record(sincePlaced(pastEvents, appendedEvents, confirmed.confirmedAt()));
                case OrderPackageSent packageSent ->
                    sent.record(sincePlaced(pastEvents, appendedEvents, packageSent.sentAt()));
                case OrderPaymentCaptured captured -> revenue.record(captured.amount());
                case OrderCompleted orderCompleted ->
                    completed.record(sincePlaced(pastEvents, appendedEvents, orderCompleted.completedAt()));
                default -> {}
            }
        }
    }

    private static Duration sincePlaced(
            List<OrderEvent> pastEvents, List<OrderEvent> appendedEvents, OffsetDateTime at) {
        return Stream.concat(pastEvents.stream(), appendedEvents.stream())
                .filter(OrderPlaced.class::isInstance)
                .map(OrderPlaced.class::cast)
                .map(placed -> Duration.between(placed.placedAt(), at))
                .findFirst()
                .orElse(Duration.ZERO);
    }

    private static Timer leadTime(MeterRegistry meters, String stage) {
        return Timer.builder("ecommerce.order.lead.time")
                .description("Time from placing an order to the stage")
                .tag(STAGE, stage)
                .publishPercentileHistogram()
                .register(meters);
    }
}
