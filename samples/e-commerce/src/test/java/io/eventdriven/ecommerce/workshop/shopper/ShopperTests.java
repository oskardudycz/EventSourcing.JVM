package io.eventdriven.ecommerce.workshop.shopper;

import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.logInAsNamedCustomer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpStatus.FOUND;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.SlowWrite;
import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPlaced;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.shop.ShopRequests;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.workshop.FaultTimings;
import io.eventdriven.ecommerce.workshop.Scenario;
import io.eventdriven.ecommerce.workshop.Scenarios;
import io.eventdriven.ecommerce.workshop.shopper.Shopper.Goal;
import io.eventdriven.ecommerce.workshop.shopper.Shopper.Purchase;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.time.MovableClock;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class ShopperTests {
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final double paymentsFailingThreshold = 0.2;

    abstract static class ShopperSpecification extends ApiE2ESpecification {
        @LocalServerPort
        private int port;

        @Autowired
        private MovableClock clock;

        protected Shopper shopper(Optional<Scenario> scenario) {
            return new Shopper(
                    new ShopClient(URI.create("http://localhost:" + port)),
                    scenario,
                    () -> clock.get().toInstant());
        }

        protected TestStep shops(Shopper shopper, Duration duration) {
            return (TestAction) () -> {
                for (var passed = Duration.ZERO; passed.compareTo(duration) < 0; passed = passed.plusSeconds(1)) {
                    clock.moveBy(Duration.ofSeconds(1));
                    shopper.runDue();
                }
            };
        }

        protected TestStep shopsUntil(Shopper shopper, Predicate<Shopper> done) {
            return (TestAction) () -> await().atMost(Duration.ofMinutes(2))
                    .pollInterval(Duration.ofMillis(50))
                    .ignoreExceptions()
                    .until(() -> {
                        clock.moveBy(Duration.ofSeconds(1));
                        shopper.runDue();
                        return done.test(shopper);
                    });
        }

        protected String progressOf(Purchase purchase) {
            return orderOf(purchase).path("progress").asString();
        }

        protected Optional<String> answeredProgressOf(Purchase purchase) {
            var result = restTestClient
                    .get()
                    .uri("/customers/{customerId}/orders/{orderId}", purchase.customerId(), purchase.orderTail())
                    .exchange()
                    .returnResult(String.class);

            return result.getStatus().is2xxSuccessful()
                    ? Optional.of(json.readTree(result.getResponseBody())
                            .path("progress")
                            .asString())
                    : Optional.empty();
        }

        protected JsonNode orderOf(Purchase purchase) {
            var body = restTestClient
                    .get()
                    .uri("/customers/{customerId}/orders/{orderId}", purchase.customerId(), purchase.orderTail())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .returnResult(String.class)
                    .getResponseBody();

            return json.readTree(body);
        }

        protected static Order.Id orderIdOf(Purchase purchase) {
            return new Order.Id(Urns.of("ecommerce", "order", purchase.orderTail()));
        }

        protected static List<Purchase> settled(Shopper shopper) {
            var purchases = shopper.purchases();

            return purchases.subList(0, Math.max(0, purchases.size() - 3));
        }

        protected static Purchase purchaseOf(Shopper shopper, String customer) {
            return shopper.purchases().stream()
                    .filter(purchase -> purchase.customer().equals(customer))
                    .findFirst()
                    .orElseThrow();
        }
    }

    @DirtiesContext
    @ActiveProfiles("in-memory")
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @Import(OutsideWorld.class)
    public static class WithoutAScenario extends ShopperSpecification {
        @Autowired
        private SandboxWarehouse warehouse;

        @Test
        public void backgroundCustomersBuyAtTheSetRate() {
            var shopper = shopper(Optional.empty());

            given().when(shops(shopper, Duration.ofMinutes(10))).then(outcome -> {
                assertThat(shopper.purchases()).hasSizeBetween(30, 61);
                assertThat(settled(shopper))
                        .allSatisfy(purchase -> assertThat(progressOf(purchase))
                                .as("Progress of %s's order, who wanted %s", purchase.customer(), purchase.goal())
                                .isEqualTo(
                                        switch (purchase.goal()) {
                                            case PackageSent -> "Completed";
                                            case CardDeclined -> "AwaitingPayment";
                                            case OutOfStockCanceled, PackageRejected -> "Canceled";
                                            default -> "unexpected";
                                        }));
                for (var goal : List.of(Goal.CardDeclined, Goal.OutOfStockCanceled, Goal.PackageRejected))
                    assertThat(shopper.purchases().stream()
                                    .filter(purchase -> purchase.goal() == goal)
                                    .count())
                            .as("Purchases that end with %s", goal)
                            .isBetween(1L, shopper.purchases().size() / 10L);
            });
        }

        @Test
        public void backgroundTrafficFiresNoAlert() {
            var shopper = shopper(Optional.empty());

            given().when(shops(shopper, Duration.ofMinutes(10))).then(outcome -> {
                var purchases = settled(shopper);
                var unpaid = purchases.stream()
                        .filter(purchase -> !List.of("Completed", "Canceled").contains(progressOf(purchase))
                                || purchase.goal() == Goal.OutOfStockCanceled)
                        .count();

                assertThat((double) unpaid / purchases.size())
                        .as("Share of payments that time out, which fires Payments failing over 20%")
                        .isPositive()
                        .isLessThan(paymentsFailingThreshold);
            });
        }

        @Test
        public void theShopperLeavesOtherCustomersPackagesAlone() {
            var customerId = UUID.randomUUID();
            var orderId = Order.Id.derivedFrom(ShoppingCart.Id.of(customerId, 1).value());
            var paymentId = Payment.Id.derivedFrom(orderId.value());
            var shipmentId = Shipment.Id.derivedFrom(orderId.value());
            var shopper = shopper(Optional.empty());

            given(
                            addProductItem(customerId, UUID.randomUUID(), 1),
                            checkOut(customerId, weakETag(0)),
                            payNow(customerId, orderId, paymentId),
                            publish(new ConfirmPaymentAuthorization(
                                    paymentId, OffsetDateTime.now().plusDays(1))))
                    .when(shops(shopper, Duration.ofMinutes(3)))
                    .then(
                            outcome -> assertThat(shopper.purchases()).isNotEmpty(),
                            outcome -> assertThat(warehouse.find(shipmentId))
                                    .hasValueSatisfying(waiting ->
                                            assertThat(waiting.status()).isEqualTo(SandboxWarehouse.Status.Waiting)));
        }

        @Test
        public void theNamedCustomersLoginIsOffWithoutAScenario() {
            given().when(logInAsNamedCustomer("Ben")).then(expectResponse(NOT_FOUND));
        }
    }

    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "workshop.scenario=compensation-and-deadlines")
    @Import(OutsideWorld.class)
    public static class InCompensationAndDeadlines extends ShopperSpecification {
        private static final Scenario scenario = Scenarios.named("compensation-and-deadlines");
        private static final Scenario.NamedCustomer jan =
                scenario.customer("Jan").orElseThrow();

        @Autowired
        private SandboxPaymentGateway paymentGateway;

        @Test
        public void aNamedCustomerShopsAtItsMoment() {
            var shopper = shopper(Optional.of(scenario));

            given().when(shops(shopper, jan.moment().minusSeconds(5)))
                    .then(outcome -> assertThat(shopper.purchases())
                            .extracting(Purchase::customer)
                            .doesNotContain("Jan", "Jo", "Kim"));

            given().when(shops(shopper, Duration.ofMinutes(3))).then(outcome -> {
                var jansPurchase = purchaseOf(shopper, "Jan");
                assertThat(jansPurchase.customerId()).isEqualTo(jan.id());
                assertThat(progressOf(jansPurchase)).as("Jan pays again").isEqualTo("Completed");
                assertThat(orderOf(jansPurchase).path("paymentId").asString())
                        .as("Jan's payment")
                        .isEqualTo(
                                Payment.Id.derivedFrom(orderIdOf(jansPurchase).value(), 2)
                                        .value());
                assertThat(progressOf(purchaseOf(shopper, "Jo")))
                        .as("Jo doesn't pay again")
                        .isEqualTo("PaymentFailed");
                assertThat(progressOf(purchaseOf(shopper, "Kim")))
                        .as("Nobody decides on Kim's package")
                        .isEqualTo("Processing");
            });
        }

        @Test
        public void aNamedCustomerLogsInWithItsFixedIdOnlyThroughTheNamedCustomersLogin() {
            given().when(logInAsNamedCustomer("Jan"))
                    .then(expectResponse(FOUND, redirectsTo("/shop/customers/%s/products".formatted(jan.id()))));

            given().when(ShopRequests.logIn("Jan"))
                    .then(expectResponse(
                            FOUND,
                            satisfying(response -> assertThat(response.headers().getLocation())
                                    .asString()
                                    .doesNotContain(jan.id().toString()))));
        }

        private TestStep thePaymentProviderIsUnreachableFor(Scenario.NamedCustomer customer) {
            return (TestAction) () -> paymentGateway.switchOnForCustomer(
                    customer.id().toString(), SandboxPaymentGateway.Fault.Unreachable);
        }

        @Test
        public void oneFailedPurchaseDoesNotStopTheShopper() {
            var kim = scenario.customer("Kim").orElseThrow();
            var shopper = shopper(Optional.of(scenario));

            given(thePaymentProviderIsUnreachableFor(kim))
                    .when(shops(shopper, Duration.ofMinutes(4)))
                    .then(outcome -> {
                        assertThat(purchaseOf(shopper, "Kim").failed()).isTrue();
                        var afterKim = shopper.purchases()
                                .subList(
                                        shopper.purchases().indexOf(purchaseOf(shopper, "Kim")) + 1,
                                        shopper.purchases().size());
                        assertThat(afterKim)
                                .filteredOn(purchase -> purchase.goal() == Goal.PackageSent)
                                .anySatisfy(purchase ->
                                        assertThat(progressOf(purchase)).isEqualTo("Completed"));
                    });
        }
    }

    @DirtiesContext
    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"eventstore.type=postgresql", "workshop.scenario=observability"})
    @Import(OutsideWorld.class)
    public static class OnTheDurableStore extends ShopperSpecification {
        private static final Scenario scenario = Scenarios.named("observability");
        private static final Scenario.NamedCustomer ben =
                scenario.customer("Ben").orElseThrow();

        @DynamicPropertySource
        static void eventStore(DynamicPropertyRegistry registry) {
            TestDatabases.addPostgreSQLEventStore(registry, TestDatabases.newPostgreSQLDatabase());
        }

        @Autowired
        private SubscriptionFaults subscriptionFaults;

        private TestStep theOrderStatusesAreSlowFor(SlowWrite slowWrite) {
            return (TestAction) () -> subscriptionFaults.switchOn(slowWrite);
        }

        @Test
        public void theShopperRetriesA503() {
            var shopper = shopper(Optional.of(scenario));
            var slowOrderStatus = new SlowWrite(
                    EventMatch.of("order-statuses", OrderPlaced.class, ben.id().toString()), Duration.ofSeconds(3));

            given(theOrderStatusesAreSlowFor(slowOrderStatus))
                    .when(shopsUntil(
                            shopper,
                            running -> running.purchases().stream()
                                    .anyMatch(purchase -> purchase.customer().equals("Ben")
                                            && answeredProgressOf(purchase).equals(Optional.of("Completed")))))
                    .then(outcome -> assertThat(meters.find("http.server.requests")
                                    .tag("status", "503")
                                    .timers())
                            .as("Answers 503 the shopper got")
                            .isNotEmpty());
        }
    }

    @DirtiesContext
    @ActiveProfiles("in-memory")
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "workshop.scenario=ordering")
    @Import(OutsideWorld.class)
    public static class InOrdering extends ShopperSpecification {
        @Autowired
        private FaultTimings timings;

        @Autowired
        private MessageFaults messageFaults;

        @Autowired
        private SandboxWarehouse warehouse;

        private Scenario scenarioWithItsTimings() {
            return Scenarios.named("ordering", timings);
        }

        private TestStep theBusFaultsAreOff() {
            return (TestAction) () -> scenarioWithItsTimings().faults().stream()
                    .map(fault -> ((Scenario.OnTheBus) fault.edge()).fault())
                    .forEach(messageFaults::switchOff);
        }

        @Test
        public void ivyCancelsHerOrderRightAfterCheckingOutAndDoesNotPay() {
            var shopper = shopper(Optional.of(scenarioWithItsTimings()));

            given(theBusFaultsAreOff())
                    .when(shops(shopper, Duration.ofMinutes(3)))
                    .then(outcome -> {
                        var ivysPurchase = purchaseOf(shopper, "Ivy");

                        assertThat(ivysPurchase.goal()).isEqualTo(Goal.CanceledRightAfterCheckout);
                        assertThat(progressOf(ivysPurchase)).isEqualTo("Canceled");
                        assertThat(orderOf(ivysPurchase).path("paymentStatus").asString())
                                .isNotEqualTo("Authorized");
                    });
        }

        @Test
        public void igorsPackageIsSentAndDeliveredAtOnceAndHeBuysAgainEveryTwoMinutes() {
            var shopper = shopper(Optional.of(scenarioWithItsTimings()));
            var igor = scenarioWithItsTimings().customer("Igor").orElseThrow();

            given(theBusFaultsAreOff())
                    .when(shops(shopper, igor.moment().plusMinutes(3)))
                    .then(outcome -> {
                        var igorsPurchases = shopper.purchases().stream()
                                .filter(purchase -> purchase.customer().equals("Igor"))
                                .toList();

                        assertThat(igorsPurchases).hasSize(2);
                        assertThat(igorsPurchases)
                                .allSatisfy(purchase ->
                                        assertThat(purchase.goal()).isEqualTo(Goal.PackageSentAndDeliveredAtOnce));
                        assertThat(warehouse.packages())
                                .filteredOn(pack -> pack.shipmentId()
                                        .value()
                                        .contains(igorsPurchases.getFirst().orderTail()))
                                .singleElement()
                                .satisfies(
                                        pack -> assertThat(pack.status()).isEqualTo(SandboxWarehouse.Status.Delivered));
                        assertThat(progressOf(igorsPurchases.getFirst())).isEqualTo("Completed");
                    });
        }
    }
}
