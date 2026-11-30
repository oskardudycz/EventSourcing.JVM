package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.logging.CapturedLogs;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class IncidentScenarioTests {
    private static final String subscriptionLogger = "io.eventdriven.core.eventstore.postgresql.PostgreSQLSubscription";

    abstract static class IncidentSpecification extends ScenarioSpecification {

        protected Scenario.NamedCustomer customer(String scenarioName) {
            return Scenarios.named(scenarioName).customers().getFirst();
        }
    }

    public abstract static class Incident01 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-01");

        @Test
        public void miasPaymentAnswersHaveNoTraceparentButKeepTheirIds() {
            var mia = customer("incident-01");
            var miasPurchase = purchaseOf(mia);

            given(scenario(workshopRuns, miasPurchase.waitingForThePayment()))
                    .when(payOnTheCheckoutPage(miasPurchase.paymentId(), card))
                    .then(outcome -> {
                        var answers =
                                KafkaTopics.recordsOf(TestDatabases.kafkaBootstrapServers(), "payments-responses")
                                        .stream()
                                        .filter(answer -> new String(answer.value(), StandardCharsets.UTF_8)
                                                .contains(
                                                        miasPurchase.paymentId().value()))
                                        .toList();

                        assertThat(answers).isNotEmpty().allSatisfy(answer -> {
                            assertThat(answer.headers().lastHeader("traceparent"))
                                    .isNull();
                            assertThat(new String(
                                            answer.headers()
                                                    .lastHeader("baggage")
                                                    .value(),
                                            StandardCharsets.UTF_8))
                                    .contains("correlationId=", "customerId=" + mia.id());
                        });
                    });
        }
    }

    public abstract static class Incident02 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-02");

        @Test
        public void noahsAuthorizationIsHandledTwiceWithOneMessageId() {
            var noahsPurchase = purchaseOf(customer("incident-02"));

            given(scenario(workshopRuns, noahsPurchase.paid()))
                    .when(sendPackage(noahsPurchase.orderId()))
                    .then(outcome -> {
                        var deliveries =
                                handlings(noahsPurchase, "PaymentAuthorized", "orders-payments-responses").stream()
                                        .map(span -> attribute(span, "messaging.message.id"))
                                        .toList();

                        assertThat(deliveries).hasSize(2);
                        assertThat(deliveries.getFirst()).isEqualTo(deliveries.getLast());
                        assertThat(eventsOf(noahsPurchase, "PaymentCaptured")).hasSize(1);
                    });
        }
    }

    public abstract static class Incident03 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-03");

        @AfterEach
        void theIncidentEndsAfterEachTest() {
            given().when(theWorkshopStops()).then();
        }

        @Test
        public void olgasPackageIsDeadLetteredByTheOrderStatusesWithTheDatabasesReason() {
            var olgasPurchase = purchaseOf(customer("incident-03"));

            given(scenario(workshopRuns, olgasPurchase.paid()))
                    .when(sendPackage(olgasPurchase.orderId()))
                    .then(
                            outcome -> await().atMost(Duration.ofSeconds(30))
                                    .untilAsserted(
                                            () -> assertThat(deadLettersOf("order-statuses"))
                                                    .anySatisfy(
                                                            deadLetter -> assertThat(deadLetter)
                                                                    .containsEntry(
                                                                            "stream_id",
                                                                            olgasPurchase
                                                                                    .streams()
                                                                                    .get(1))
                                                                    .hasEntrySatisfying(
                                                                            "reason",
                                                                            reason -> assertThat((String) reason)
                                                                                    .contains(
                                                                                            "value too long for type character varying(255)")))));
        }

        @Test
        public void anotherCustomersOrderPageStaysUpToDateAfterOlgasPackage() {
            var olgasPurchase = purchaseOf(customer("incident-03"));
            var laterPurchase = anotherCustomersPurchase();

            given(scenario(workshopRuns, olgasPurchase.paid(), laterPurchase.checkedOut()))
                    .when(sendPackage(olgasPurchase.orderId()))
                    .then(outcome -> await().atMost(Duration.ofSeconds(30))
                            .untilAsserted(() ->
                                    assertThat(deadLettersOf("order-statuses")).isNotEmpty()));

            given().when(getOrderStatus(laterPurchase.customerId(), laterPurchase.orderId()))
                    .then(expectResponse(OK));
        }
    }

    public abstract static class Incident04 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-04");

        @Autowired
        private FaultTimings timings;

        @Test
        public void piasOrderPageAnswers503WhileHerViewFallsBehind() {
            var pia = purchaseOf(customer("incident-04"));
            var piasCart = waitingOnlyFor(pia.cart(), "carts");
            var piasCheckedOutCart = scenario(
                    workshopRuns,
                    piasCart,
                    waitingOnlyFor(pia.checkOut(), "shopping-carts-external", "orders-shopping_carts-external"));

            given(piasCheckedOutCart)
                    .when(attempt(getOrderStatus(pia.customerId(), pia.orderId())))
                    .then(expectResponse(SERVICE_UNAVAILABLE, headers(Map.of("Retry-After", "1"))));
        }

        @Test
        public void piasOrderIsAnsweredOnceHerViewHasCaughtUp() {
            var pia = purchaseOf(customer("incident-04"));
            var piasCart = waitingOnlyFor(pia.cart(), "carts");
            var piasCheckedOutCart = scenario(
                    workshopRuns,
                    piasCart,
                    waitingOnlyFor(pia.checkOut(), "shopping-carts-external", "orders-shopping_carts-external"));
            var piasViewHasCaughtUp = scenario(piasCheckedOutCart, time.passesUntilNothingIsHeld(timings.slowWrite()));

            given(piasViewHasCaughtUp)
                    .when(getOrderStatus(pia.customerId(), pia.orderId()))
                    .then(expectResponse(OK));
        }
    }

    public abstract static class Incident05 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-05");

        @Test
        public void quinnsPackageLeftButTheCaptureWasRefused() {
            var quinnsPurchase = purchaseOf(customer("incident-05"));

            given(scenario(workshopRuns, quinnsPurchase.paid()))
                    .when(sendPackage(quinnsPurchase.orderId()))
                    .then(outcome -> {
                        assertThat(eventsOf(quinnsPurchase, "PackageWasSent")).hasSize(1);
                        assertThat(eventsOf(quinnsPurchase, "PaymentCaptureFailed"))
                                .hasSize(1);
                        assertThat(eventsOf(quinnsPurchase, "PaymentCaptured")).isEmpty();
                        assertThat(eventsOf(quinnsPurchase, "OrderCompleted")).isEmpty();
                    });
        }
    }

    public abstract static class Incident06 extends IncidentSpecification {
        private final TestStep workshopRuns = theWorkshopRuns("incident-06");

        @Test
        public void leasRevenueIsCountedOnce() {
            var leasPurchase = purchaseOf(customer("incident-06"));

            given(scenario(workshopRuns, leasPurchase.paid()))
                    .when(sendPackage(leasPurchase.orderId()))
                    .then(
                            expectMetric("ecommerce.order.revenue", Map.of(), 1),
                            outcome -> assertThat(eventsOf(leasPurchase, "OrderCompleted"))
                                    .hasSize(1));
        }

        @Test
        public void leasOrderStatusIsRightAndTheOrderStatusesMovedPastHerCapture() {
            var leasPurchase = purchaseOf(customer("incident-06"));

            given(scenario(workshopRuns, leasPurchase.paid()))
                    .when(sendPackage(leasPurchase.orderId()))
                    .then(outcome -> {
                        assertThat(stored(
                                        "select progress from order_status where order_id_value = ?",
                                        leasPurchase.orderId().value()))
                                .singleElement()
                                .satisfies(
                                        row -> assertThat(row.get("progress")).hasToString("Completed"));
                        var captured = ((Number) stored(
                                                "select max(global_position) as position from messages"
                                                        + " where stream_id = ? and message_type like '%OrderPaymentCaptured'",
                                                leasPurchase.streams().get(1))
                                        .getFirst()
                                        .get("position"))
                                .longValue();
                        assertThat(stored(
                                        "select processor_id from processor_checkpoints"
                                                + " where processor_id = 'order-statuses' and last_processed_position < ?",
                                        captured))
                                .isEmpty();
                    });
        }

        @Test
        public void theOrderStatusesFailOnceWithPostgreSQLsSerializationFailureAndContinue() {
            var leasPurchase = purchaseOf(customer("incident-06"));

            try (var logs = new CapturedLogs(subscriptionLogger)) {
                given(scenario(workshopRuns, leasPurchase.paid()))
                        .when(sendPackage(leasPurchase.orderId()))
                        .then(outcome -> {
                            assertThat(logs.messages())
                                    .filteredOn(message -> message.startsWith(
                                            "Subscription 'order-statuses' failed; it continues from its checkpoint"))
                                    .hasSize(1);
                            assertThat(logs.errors())
                                    .singleElement()
                                    .satisfies(error -> assertThat(stackTraceOf(error))
                                            .contains(
                                                    "could not serialize access due to read/write dependencies among transactions")
                                            .doesNotContain("faults")
                                            .doesNotContain("Where:"));
                        });
            }
        }

        private static String stackTraceOf(Throwable error) {
            var written = new StringWriter();
            error.printStackTrace(new PrintWriter(written));
            return written.toString();
        }
    }
}
