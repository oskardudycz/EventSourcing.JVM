package io.eventdriven.ecommerce.workshop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageEnvelope;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.faults.FaultyMessageBus;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.core.messaging.inmemory.InMemoryMessageBus;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPlaced;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import io.eventdriven.ecommerce.shipments.external.ShipmentExternalEvent.StockReserved;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.AtThePaymentProvider;
import io.eventdriven.ecommerce.workshop.Scenario.AtTheWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.InTheDatabase;
import io.eventdriven.ecommerce.workshop.Scenario.InTheStore;
import io.eventdriven.ecommerce.workshop.Scenario.OnTheBus;
import io.eventdriven.ecommerce.workshop.Scenario.ScenarioFault;
import io.eventdriven.ecommerce.workshop.Scenario.Switch;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.messaging.DirectMessageBus;
import io.eventdriven.testing.time.MovableClock;
import io.eventdriven.testing.tracing.TestTracing;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

public class ScenarioTests {
    private static final FaultTimings timings =
            new FaultTimings(Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
    private static final List<String> exercises = List.of(
            "tools",
            "integration",
            "observability",
            "idempotency",
            "delivery-guarantees",
            "concurrency-and-consistency",
            "ordering",
            "compensation-and-deadlines",
            "tests");
    private static final List<String> incidents =
            List.of("incident-01", "incident-02", "incident-03", "incident-04", "incident-05", "incident-06");
    private static final String channel = "scenario-tests";
    private static final JdbcTemplate views = viewsDatabase();

    private final TestTracing tracing = new TestTracing();
    private final MessageContext context = tracing.messageContext();
    private final MovableClock clock = new MovableClock();
    private final ClockHolds holds = new ClockHolds(clock);
    private final MessageFaults messageFaults = new MessageFaults(clock);
    private final SubscriptionFaults subscriptionFaults = new SubscriptionFaults(holds);
    private final SandboxPaymentGateway paymentGateway =
            new SandboxPaymentGateway(new DirectMessageBus(), context, new MovableClock(), Duration.ofMinutes(10));
    private final List<ConfirmPackageSent> sentPackages = new CopyOnWriteArrayList<>();
    private final SandboxWarehouse warehouse = new SandboxWarehouse(recordingSentPackages(), context, Set.of());
    private final DatabaseFaults databaseFaults = new DatabaseFaults(views);
    private final FaultyMessageBus bus = new FaultyMessageBus(
            new InMemoryMessageBus(
                    context,
                    List.of(new MessageRoutes().routeTarget(message -> true, channel)),
                    List.of(new MessageChannel(channel)),
                    List.of(new MessageQueue(channel, channel, "#"))),
            messageFaults,
            context,
            holds);
    private final List<MessageEnvelope<Object>> delivered = new CopyOnWriteArrayList<>();
    private final String anotherCustomer = UUID.randomUUID().toString();

    static Stream<String> exerciseScenarios() {
        return exercises.stream();
    }

    static Stream<String> allScenarios() {
        return Stream.concat(exercises.stream(), incidents.stream());
    }

    static Stream<String> incidentScenarios() {
        return incidents.stream();
    }

    @BeforeEach
    void listenOnTheBus() {
        bus.subscribe(
                channel, List.of(PaymentExternalEvent.PaymentAuthorized.class, StockReserved.class), delivered::add);
    }

    @AfterEach
    void closeTheBus() throws Exception {
        bus.close();
    }

    @ParameterizedTest
    @MethodSource("allScenarios")
    public void aScenarioTurnsOnItsFaultsOnlyForItsNamedCustomers(String name) {
        var scenario = Scenarios.named(name, timings);

        var running = start(scenario);

        for (var fault : scenario.faults()) {
            assertThat(running.isOn(fault)).as("%s on", fault.label()).isEqualTo(fault.when() != Switch.OffAtStart);
            if (fault.when() == Switch.OffAtStart) continue;

            var namedCustomer = fault.customerId().orElseThrow();
            assertThat(scenario.customers())
                    .as("the named customers of %s", name)
                    .anySatisfy(customer -> assertThat(customer.id().toString()).isEqualTo(namedCustomer));
            assertThat(hits(fault, namedCustomer))
                    .as("%s, acting as the named customer", fault.label())
                    .isTrue();
            assertThat(hits(fault, anotherCustomer))
                    .as("%s, acting as another customer", fault.label())
                    .isFalse();
        }
    }

    @ParameterizedTest
    @MethodSource("incidentScenarios")
    public void anIncidentTurnsOnItsFaultWithoutNamingItsExercise(String name) {
        var scenario = Scenarios.named(name, timings);

        var running = start(scenario);

        assertThat(scenario.faults())
                .isNotEmpty()
                .allSatisfy(fault -> assertThat(running.isOn(fault)).isTrue());
        assertThat(scenario.customers()).hasSize(1);
        assertThat(running.switches()).as("switches the page shows").isEmpty();
        assertThat(running.offersTheSlowView()).isFalse();
        for (var exercise : exercises.subList(1, 8))
            assertThat(describe(scenario)).doesNotContainIgnoringCase(exercise);
    }

    @Test
    public void theTrainerSwitchesTheBrokerOutageEvasStockCheckAndFinnsTrackingNumbersInDeliveryGuarantees() {
        var running = start(Scenarios.named("delivery-guarantees", timings));

        assertThat(running.switches())
                .extracting(WorkshopScenario.LiveSwitch::id, WorkshopScenario.LiveSwitch::on)
                .containsExactlyInAnyOrder(
                        tuple("broker-unreachable", false),
                        tuple("eva-stock-check-fails", true),
                        tuple("finn-too-long-tracking-numbers", false));
    }

    @Test
    public void orderingDelaysTheStockOfGabyAndIvyAndHoldsTheQueueBehindIgorsSend() {
        var scenario = Scenarios.named("ordering", timings);

        assertThat(scenario.faults())
                .extracting(ScenarioFault::id)
                .containsExactlyInAnyOrder(
                        "gaby-stock-reserved-delayed", "ivy-stock-reserved-delayed", "igor-confirm-package-sent-slow");
        assertThat(scenario.customers())
                .extracting(Scenario.NamedCustomer::name)
                .containsExactly("Gaby", "Hugo", "Ivy", "Igor");
        assertThat(scenario.customer("Igor").orElseThrow().buysAgainEvery()).isEqualTo(Duration.ofMinutes(2));
        assertThat(scenario.offersTwoConsumersPerQueue()).isTrue();
        assertThat(start(scenario).switches()).isEmpty();
    }

    @Test
    public void concurrencyAndConsistencyHasNoNamedCustomersAndOnlyTheSlowView() {
        var scenario = Scenarios.named("concurrency-and-consistency", timings);

        assertThat(scenario.customers()).isEmpty();
        assertThat(scenario.faults()).isEmpty();
        assertThat(scenario.offersTheSlowView()).isTrue();
        assertThat(scenario.offersTwoConsumersPerQueue()).isFalse();
    }

    @Test
    public void withoutAScenarioNoFaultIsOn() {
        var running = new WorkshopScenario(
                Optional.empty(), messageFaults, subscriptionFaults, paymentGateway, warehouse, databaseFaults);

        assertThat(running.scenario()).isEmpty();
        assertThat(running.switches()).isEmpty();
        assertThat(publishedFor(UUID.randomUUID().toString(), examplePaymentAuthorized()))
                .hasSize(1);
    }

    @Test
    public void namedCustomersHaveTheSameIdsInEveryRun() {
        assertThat(Scenarios.named("observability").customer("Ben"))
                .hasValueSatisfying(
                        ben -> assertThat(ben.id()).isEqualTo(UUID.fromString("de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1")));
        assertThat(Scenarios.named("observability").customer("Chloe")).isEmpty();
    }

    @ActiveProfiles("in-memory")
    @SpringBootTest
    @Import(OutsideWorld.class)
    public static class InTheApplication {
        @Autowired
        private SubscriptionFaults subscriptionFaults;

        @ParameterizedTest
        @MethodSource("io.eventdriven.ecommerce.workshop.ScenarioTests#allScenarios")
        public void everyStoreFaultNamesASubscriptionThatHandlesItsEvent(String name) {
            for (var fault : Scenarios.named(name, timings).faults()) {
                if (!(fault.edge() instanceof InTheStore store)) continue;

                var match = store.fault().match();
                var subscriptions = subscriptionFaults.subscriptionsHandling(
                        match.type() == Object.class ? OrderPlaced.class : match.type());
                if (match.subscription() == null)
                    assertThat(subscriptions).as(fault.label()).isNotEmpty();
                else assertThat(subscriptions).as(fault.label()).contains(match.subscription());
            }
        }
    }

    private WorkshopScenario start(Scenario scenario) {
        return new WorkshopScenario(
                Optional.of(scenario), messageFaults, subscriptionFaults, paymentGateway, warehouse, databaseFaults);
    }

    private boolean hits(ScenarioFault fault, String customerId) {
        return switch (fault.edge()) {
            case OnTheBus onTheBus -> hitsOnTheBus(onTheBus, customerId);
            case InTheStore inTheStore ->
                inTheStore.fault().match().customerId().equals(customerId)
                        && subscriptionFaults.isOn(inTheStore.fault());
            case AtThePaymentProvider provider -> failsFor(customerId, () -> paymentGateway.capture(paymentId(), 10));
            case InTheDatabase database -> committingTheCapturedPaymentFailsFor(customerId);
            case AtTheWarehouse place
            when place.fault() == SandboxWarehouse.Fault.TooLongTrackingNumbers ->
                sendsATooLongTrackingNumberFor(customerId);
            case AtTheWarehouse place ->
                failsFor(
                        customerId,
                        () -> warehouse.isInStock(shipmentId(), new Shipment.ProductItem(UUID.randomUUID(), 1)));
        };
    }

    private boolean hitsOnTheBus(OnTheBus onTheBus, String customerId) {
        var message = onTheBus.fault().match().type() == StockReserved.class
                ? new StockReserved(shipmentId(), "order", OffsetDateTime.now())
                : onTheBus.fault().match().type() == ConfirmPackageSent.class
                        ? new ConfirmPackageSent(shipmentId(), "carrier", "tracking")
                        : examplePaymentAuthorized();
        if (onTheBus.fault() instanceof MessageFaults.SlowHandling slow)
            return messageFaults.isOn(slow) && slow.match().matches(message, Optional.of(customerId));

        var span = tracing.tracer().nextSpan().name("publisher").start();
        List<MessageEnvelope<Object>> published;
        try (var _ = tracing.tracer().withSpan(span)) {
            published = publishedFor(customerId, message);
        } finally {
            span.end();
        }

        return switch (onTheBus.fault()) {
            case MessageFaults.RemoveTraceContext _ ->
                published.getFirst().metadata().traceId() == null;
            case MessageFaults.DeliverTwice _ -> published.size() == 2;
            case MessageFaults.Delay _ -> published.isEmpty();
            case MessageFaults.FailEveryPublish _ -> false;
            case MessageFaults.SlowHandling _ -> false;
        };
    }

    private List<MessageEnvelope<Object>> publishedFor(String customerId, Object message) {
        delivered.clear();

        try (var _ = context.forCustomer(customerId)) {
            bus.publish(List.of(message));
        }

        return List.copyOf(delivered);
    }

    private boolean sendsATooLongTrackingNumberFor(String customerId) {
        var shipmentId = shipmentId();
        try (var _ = context.forCustomer(customerId)) {
            warehouse.request(shipmentId, new Shipment.ProductItem[] {new Shipment.ProductItem(UUID.randomUUID(), 1)});
        }
        warehouse.send(shipmentId);

        return sentPackages.stream()
                .anyMatch(sent -> sent.shipmentId().equals(shipmentId)
                        && sent.trackingNumber().length() > 255);
    }

    private boolean committingTheCapturedPaymentFailsFor(String customerId) {
        views.update("insert into order_status (customer_id, payment) values (?::uuid, 'Authorized')", customerId);
        try {
            views.update("update order_status set payment = 'Captured' where customer_id = ?::uuid", customerId);
            return false;
        } catch (DataAccessException failed) {
            return failed.getMessage().contains("could not serialize access");
        }
    }

    private static JdbcTemplate viewsDatabase() {
        var database = TestDatabases.newPostgreSQLDatabase();
        var views =
                new JdbcTemplate(new DriverManagerDataSource(database.url(), database.username(), database.password()));
        views.execute("create table order_status (customer_id uuid, payment varchar(255))");
        return views;
    }

    private DirectMessageBus recordingSentPackages() {
        var bus = new DirectMessageBus();
        bus.use(envelope -> {
            if (envelope.message() instanceof ConfirmPackageSent sent) sentPackages.add(sent);
        });
        return bus;
    }

    private boolean failsFor(String customerId, Runnable call) {
        try (var _ = context.forCustomer(customerId)) {
            call.run();
            return false;
        } catch (IllegalStateException refused) {
            return true;
        }
    }

    private static PaymentExternalEvent.PaymentAuthorized examplePaymentAuthorized() {
        return new PaymentExternalEvent.PaymentAuthorized("order", paymentId(), OffsetDateTime.now());
    }

    private static Payment.Id paymentId() {
        return Payment.Id.of(UUID.randomUUID());
    }

    private static Shipment.Id shipmentId() {
        return Shipment.Id.of(UUID.randomUUID());
    }

    private static String describe(Scenario scenario) {
        return scenario.name() + " "
                + scenario.faults().stream().map(ScenarioFault::label).toList() + " "
                + scenario.faults().stream().map(ScenarioFault::id).toList() + " "
                + scenario.customers();
    }
}
