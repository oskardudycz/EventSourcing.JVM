package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record Scenario(
        String name,
        List<NamedCustomer> customers,
        List<ScenarioFault> faults,
        boolean offersTheSlowView,
        boolean offersTwoConsumersPerQueue,
        boolean rollsBackAppends) {
    public Scenario(String name, List<NamedCustomer> customers, List<ScenarioFault> faults) {
        this(name, customers, faults, false, false, false);
    }

    public Scenario offeringTheSlowView() {
        return new Scenario(name, customers, faults, true, offersTwoConsumersPerQueue, rollsBackAppends);
    }

    public Scenario offeringTwoConsumersPerQueue() {
        return new Scenario(name, customers, faults, offersTheSlowView, true, rollsBackAppends);
    }

    public Scenario rollingBackAnAppendEveryMinute() {
        return new Scenario(name, customers, faults, offersTheSlowView, offersTwoConsumersPerQueue, true);
    }

    public enum Plays {
        BuysPaysAndGetsThePackageSent,
        BuysAndPays,
        CancelsAndThenPays,
        CancelsRightAfterCheckout,
        BuysPaysAndGetsThePackageSentAndDeliveredAtOnce,
        PaysAgainAfterTheCaptureFailed
    }

    public record NamedCustomer(
            String name, UUID id, Duration moment, @Nullable Duration buysAgainEvery, Plays plays) {
        public static NamedCustomer of(String name, String id, Duration moment, Plays plays) {
            return new NamedCustomer(name, UUID.fromString(id), moment, null, plays);
        }

        public NamedCustomer buyingAgainEvery(Duration interval) {
            return new NamedCustomer(name, id, moment, interval, plays);
        }
    }

    public enum Switch {
        AlwaysOn,
        OnAtStart,
        OffAtStart
    }

    public sealed interface Edge {}

    public record OnTheBus(MessageFaults.Fault fault) implements Edge {}

    public record InTheStore(SubscriptionFaults.Fault fault) implements Edge {}

    public record AtThePaymentProvider(String customerId, SandboxPaymentGateway.Fault fault) implements Edge {}

    public record AtTheWarehouse(String customerId, SandboxWarehouse.Fault fault) implements Edge {}

    public record InTheDatabase(String customerId, DatabaseFaults.Fault fault) implements Edge {}

    public record ScenarioFault(String id, String label, Switch when, Edge edge) {
        public Optional<String> customerId() {
            return Optional.ofNullable(
                    switch (edge) {
                        case OnTheBus bus -> bus.fault().match().customerId();
                        case InTheStore store -> store.fault().match().customerId();
                        case AtThePaymentProvider provider -> provider.customerId();
                        case AtTheWarehouse warehouse -> warehouse.customerId();
                        case InTheDatabase database -> database.customerId();
                    });
        }
    }

    public Optional<NamedCustomer> customer(String name) {
        return customers.stream()
                .filter(customer -> customer.name().equals(name))
                .findFirst();
    }
}
