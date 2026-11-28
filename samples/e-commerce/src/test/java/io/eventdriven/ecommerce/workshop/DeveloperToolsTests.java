package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.workshop.WorkshopRequests.developerToolsPage;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.switchFault;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.SEE_OTHER;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailEveryWrite;
import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderConfirmed;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.shop.ShopVisitor;
import io.eventdriven.testing.api.ApiE2ESpecification;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** The Developer tools page, where the trainer and attendees switch the faults of the running scenario. */
public class DeveloperToolsTests {
    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "workshop.scenario=delivery-guarantees")
    @Import(OutsideWorld.class)
    public static class InDeliveryGuarantees extends ApiE2ESpecification {
        @Autowired
        private WorkshopScenario workshopScenario;

        @Autowired
        private MessageContext messageContext;

        @Autowired
        private MessageBus messageBus;

        @Autowired
        private SandboxWarehouse warehouse;

        @Autowired
        private SubscriptionFaults subscriptionFaults;

        @Test
        public void switchingTheBrokerOutageOnAndOffFailsAndRestoresEveryPublishWithoutARestart() {
            given().when(switchFault("broker-unreachable", true))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThatThrownBy(() -> messageBus.publish(List.of(new Object())))
                                    .isInstanceOf(UncheckedIOException.class));

            given().when(switchFault("broker-unreachable", false))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(isOn("broker-unreachable")).isFalse());
        }

        @Test
        public void switchingEvasStockCheckOffAndOnRestoresAndFailsHerStockCheckWithoutARestart() {
            given().when(switchFault("eva-stock-check-fails", false))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(evasStockCheckFails()).isFalse());

            given().when(switchFault("eva-stock-check-fails", true))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(evasStockCheckFails()).isTrue());
        }

        @Test
        public void switchingFinnsWriteFaultOnAndOffTakesEffectWithoutARestart() {
            var finn = Scenarios.named("delivery-guarantees").customer("Finn").orElseThrow();
            var finnsWrite = new FailEveryWrite(EventMatch.of(
                    "order-statuses", OrderConfirmed.class, finn.id().toString()));

            given().when(switchFault("finn-order-status-write-fails", true))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(subscriptionFaults.isOn(finnsWrite))
                                    .isTrue());

            given().when(switchFault("finn-order-status-write-fails", false))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(subscriptionFaults.isOn(finnsWrite))
                                    .isFalse());
        }

        private boolean evasStockCheckFails() {
            var eva = Scenarios.named("delivery-guarantees").customer("Eva").orElseThrow();

            try (var _ = messageContext.forCustomer(eva.id().toString())) {
                warehouse.isInStock(Shipment.Id.of(UUID.randomUUID()), new Shipment.ProductItem(UUID.randomUUID(), 1));
                return false;
            } catch (IllegalStateException refused) {
                return true;
            }
        }

        @Test
        public void thePageNamesTheScenarioAndShowsWhichOfItsFaultsAreOn() {
            given().when(developerToolsPage())
                    .then(expectResponse(
                            OK,
                            htmlContaining(
                                    "delivery-guarantees",
                                    "The message broker is unreachable for 3 minutes",
                                    "The warehouse&#39;s stock check fails for Eva",
                                    "Writing Finn&#39;s confirmed order to the order statuses fails",
                                    "Switch off")));
        }

        @Test
        public void switchingAFaultTheScenarioDoesNotHaveIsNotFound() {
            given().when(switchFault("ben-payment-answers", true)).then(expectResponse(NOT_FOUND));
        }

        private boolean isOn(String fault) {
            return workshopScenario.switches().stream()
                    .filter(live -> live.id().equals(fault))
                    .findFirst()
                    .orElseThrow()
                    .on();
        }
    }

    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "workshop.scenario=incident-03")
    @Import(OutsideWorld.class)
    public static class InAnIncident extends ApiE2ESpecification {
        @Test
        public void thePageNamesNoExerciseAndOffersNoSwitch() {
            given().when(developerToolsPage())
                    .then(expectResponse(
                            OK,
                            htmlContaining("incident-03"),
                            htmlNotContaining(
                                    "delivery-guarantees",
                                    "concurrency-and-consistency",
                                    "Olga",
                                    "order statuses",
                                    "Switch on",
                                    "Switch off")));
        }
    }

    @ActiveProfiles("in-memory")
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @Import(OutsideWorld.class)
    public static class WithoutAScenario extends ApiE2ESpecification {
        @Test
        public void thePageSaysNoScenarioRunsAndOffersNoSwitch() {
            given().when(developerToolsPage())
                    .then(expectResponse(
                            OK,
                            htmlContaining("No scenario runs"),
                            htmlNotContaining("Switch on", "Switch off", "Slow view")));
        }

        @Test
        public void theSlowViewIsNotFoundOutsideTheScenarioThatOffersIt() {
            given().when(new ShopVisitor(restTestClient).switchesTheSlowView(true))
                    .then(expectResponse(NOT_FOUND));
        }
    }

    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "workshop.scenario=concurrency-and-consistency")
    @Import(OutsideWorld.class)
    public static class InConcurrencyAndConsistency extends ApiE2ESpecification {
        @Autowired
        private SubscriptionFaults subscriptionFaults;

        private ShopVisitor visitor;

        @BeforeEach
        void openABrowser() {
            visitor = new ShopVisitor(restTestClient);
        }

        @Test
        public void theSlowViewFaultAppliesOnlyToTheLoggedInCustomer() {
            var otherCustomer = UUID.randomUUID().toString();

            given(visitor.logsInAs("Ida"))
                    .when(visitor.switchesTheSlowView(true))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(subscriptionFaults.isOn(Scenarios.slowOrderStatuses(
                                            visitor.customerId().toString())))
                                    .isTrue(),
                            outcome -> assertThat(subscriptionFaults.isOn(Scenarios.slowOrderStatuses(otherCustomer)))
                                    .isFalse());

            given().when(visitor.opensTheDeveloperTools())
                    .then(expectResponse(OK, htmlContaining("Switch off: Slow down my order statuses")));

            given().when(visitor.switchesTheSlowView(false))
                    .then(
                            expectResponse(SEE_OTHER),
                            outcome -> assertThat(subscriptionFaults.isOn(Scenarios.slowOrderStatuses(
                                            visitor.customerId().toString())))
                                    .isFalse());
        }

        @Test
        public void aVisitorWhoIsNotLoggedInIsSentToTheLoginToSlowTheView() {
            given().when(visitor.switchesTheSlowView(true)).then(expectResponse(SEE_OTHER, redirectsTo("/shop/login")));
        }
    }
}
