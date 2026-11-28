package io.eventdriven.ecommerce;

import static io.eventdriven.ecommerce.payments.PaymentRequests.providerRefusesEverythingAfterAuthorizing;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.warehouseSendsThePackage;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailOnceAfterHandling;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPaymentCaptured;
import io.eventdriven.ecommerce.orders.OrderFacade;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Purchases on the stores that keep their subscriptions' checkpoints and deliver an event again after a failure. */
public abstract class DurablePurchaseTests extends PurchaseTests {
    @Autowired
    private SubscriptionFaults subscriptionFaults;

    @Autowired
    private SubscriptionCheckpoints checkpoints;

    @Test
    public void aSubscriptionFailingOnceAfterTheCaptureStillCountsTheRevenueOnce() {
        var orderStream = OrderFacade.mapToStreamId(orderId);

        given(paidOrder, everySubscriptionFailsOnceAfterHandlingTheCapture())
                .when(warehouseSendsThePackage(shipmentId))
                .then(
                        expectAppended("OrderPaymentCaptured", 1),
                        expectMetric("ecommerce.order.revenue", Map.of(), 1),
                        outcome -> assertThat(subscriptionFaults.subscriptionsHandling(OrderPaymentCaptured.class))
                                .isNotEmpty()
                                .allSatisfy(subscription -> assertThat(subscriptionFaults.deliveriesOf(
                                                subscription, orderStream, OrderPaymentCaptured.class))
                                        .as("Deliveries of OrderPaymentCaptured to %s", subscription)
                                        .isEqualTo(2)));
    }

    @Test
    public void thereIsNoOrderMetricsSubscription() {
        given(paidOrder, providerRefusesEverythingAfterAuthorizing(paymentId))
                .when(warehouseSendsThePackage(shipmentId))
                .then(
                        outcome -> assertThat(checkpoints.lastProcessed("order-metrics"))
                                .isEmpty(),
                        outcome -> assertThat(gauge("ecommerce.orders.in.progress"))
                                .isPositive(),
                        outcome -> assertThat(gauge("ecommerce.orders.awaiting.payment"))
                                .isPositive());
    }

    private double gauge(String name) {
        assertThat(meters).as("Reading a gauge needs a meter registry").isNotNull();

        var gauge = meters.find(name).gauge();
        assertThat(gauge).as("Gauge %s", name).isNotNull();

        return gauge.value();
    }

    private TestStep everySubscriptionFailsOnceAfterHandlingTheCapture() {
        return (TestAction) () -> subscriptionFaults.switchOn(new FailOnceAfterHandling(
                EventMatch.inEverySubscription(OrderPaymentCaptured.class, customerId.toString())));
    }
}
