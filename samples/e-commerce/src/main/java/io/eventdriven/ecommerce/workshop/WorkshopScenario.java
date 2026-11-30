package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.AtThePaymentProvider;
import io.eventdriven.ecommerce.workshop.Scenario.AtTheWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.InTheDatabase;
import io.eventdriven.ecommerce.workshop.Scenario.InTheStore;
import io.eventdriven.ecommerce.workshop.Scenario.OnTheBus;
import io.eventdriven.ecommerce.workshop.Scenario.ScenarioFault;
import io.eventdriven.ecommerce.workshop.Scenario.Switch;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

public class WorkshopScenario {
    public record LiveSwitch(String id, String label, boolean on) {}

    private volatile Optional<Scenario> scenario;
    private final MessageFaults messageFaults;
    private final SubscriptionFaults subscriptionFaults;
    private final SandboxPaymentGateway paymentGateway;
    private final SandboxWarehouse warehouse;
    private final DatabaseFaults databaseFaults;

    public WorkshopScenario(
            Optional<Scenario> scenario,
            MessageFaults messageFaults,
            SubscriptionFaults subscriptionFaults,
            SandboxPaymentGateway paymentGateway,
            SandboxWarehouse warehouse,
            DatabaseFaults databaseFaults) {
        this.scenario = scenario;
        this.messageFaults = messageFaults;
        this.subscriptionFaults = subscriptionFaults;
        this.paymentGateway = paymentGateway;
        this.warehouse = warehouse;
        this.databaseFaults = databaseFaults;

        faults().stream().filter(fault -> fault.when() != Switch.OffAtStart).forEach(fault -> switchTo(fault, true));
    }

    public void runs(Optional<Scenario> next) {
        messageFaults.switchOffEverything();
        subscriptionFaults.switchOffEverything();
        faults().forEach(fault -> switchTo(fault, false));
        scenario = next;
        faults().stream().filter(fault -> fault.when() != Switch.OffAtStart).forEach(fault -> switchTo(fault, true));
    }

    public Optional<Scenario> scenario() {
        return scenario;
    }

    public boolean offersTheSlowView() {
        return scenario.map(Scenario::offersTheSlowView).orElse(false);
    }

    public boolean offersTwoConsumersPerQueue() {
        return scenario.map(Scenario::offersTwoConsumersPerQueue).orElse(false);
    }

    public List<LiveSwitch> switches() {
        return faults().stream()
                .filter(fault -> fault.when() != Switch.AlwaysOn)
                .map(fault -> new LiveSwitch(fault.id(), fault.label(), isOn(fault)))
                .toList();
    }

    public void switchOn(String id) {
        switchTo(liveFault(id), true);
    }

    public void switchOff(String id) {
        switchTo(liveFault(id), false);
    }

    public boolean isOn(ScenarioFault fault) {
        return switch (fault.edge()) {
            case OnTheBus bus -> messageFaults.isOn(bus.fault());
            case InTheStore store -> subscriptionFaults.isOn(store.fault());
            case AtThePaymentProvider provider ->
                paymentGateway.isOnForCustomer(provider.customerId(), provider.fault());
            case AtTheWarehouse place -> warehouse.isOnForCustomer(place.customerId(), place.fault());
            case InTheDatabase database -> databaseFaults.isOnForCustomer(database.customerId(), database.fault());
        };
    }

    private void switchTo(ScenarioFault fault, boolean on) {
        switch (fault.edge()) {
            case OnTheBus bus -> {
                if (on) messageFaults.switchOn(bus.fault());
                else messageFaults.switchOff(bus.fault());
            }
            case InTheStore store -> {
                if (on) subscriptionFaults.switchOn(store.fault());
                else subscriptionFaults.switchOff(store.fault());
            }
            case AtThePaymentProvider provider -> {
                if (on) paymentGateway.switchOnForCustomer(provider.customerId(), provider.fault());
                else paymentGateway.switchOffForCustomer(provider.customerId(), provider.fault());
            }
            case AtTheWarehouse place -> {
                if (on) warehouse.switchOnForCustomer(place.customerId(), place.fault());
                else warehouse.switchOffForCustomer(place.customerId(), place.fault());
            }
            case InTheDatabase database -> {
                if (on) databaseFaults.switchOnForCustomer(database.customerId(), database.fault());
                else databaseFaults.switchOffForCustomer(database.customerId(), database.fault());
            }
        }
    }

    private ScenarioFault liveFault(String id) {
        return faults().stream()
                .filter(fault -> fault.when() != Switch.AlwaysOn && fault.id().equals(id))
                .findFirst()
                .orElseThrow(
                        () -> new NoSuchElementException("The scenario has no fault '%s' to switch".formatted(id)));
    }

    private List<ScenarioFault> faults() {
        return scenario.map(Scenario::faults).orElse(List.of());
    }
}
