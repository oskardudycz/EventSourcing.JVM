package io.eventdriven.ecommerce.shipments.sandbox;

import static io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse.Fault.StockCheckFails;
import static io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse.Fault.TooLongTrackingNumbers;
import static io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse.Fault.Unreachable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import io.eventdriven.testing.messaging.DirectMessageBus;
import io.eventdriven.testing.tracing.TestTracing;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

public class SandboxWarehouseTests {
    private final MessageContext context = new TestTracing().messageContext();
    private final SandboxWarehouse warehouse = new SandboxWarehouse(new DirectMessageBus(), context, Set.of());
    private final String customer = UUID.randomUUID().toString();
    private final String otherCustomer = UUID.randomUUID().toString();
    private final Shipment.Id shipmentId = shipment();
    private final Shipment.Id otherShipmentId = shipment();
    private final Shipment.ProductItem shoes = new Shipment.ProductItem(UUID.randomUUID(), 2);
    private final Shipment.ProductItem shirt = new Shipment.ProductItem(UUID.randomUUID(), 1);

    @Test
    public void anUnreachableShipmentFailsItsRequests() {
        warehouse.switchOn(shipmentId, Unreachable);

        assertThatThrownBy(() -> warehouse.request(shipmentId, new Shipment.ProductItem[] {shoes}))
                .isInstanceOf(IllegalStateException.class);
        warehouse.request(otherShipmentId, new Shipment.ProductItem[] {shoes});

        assertThat(warehouse.find(shipmentId)).isEmpty();
        assertThat(warehouse.find(otherShipmentId)).isPresent();
    }

    @Test
    public void aFailingStockCheckFailsThatShipmentsReservation() {
        warehouse.switchOn(shipmentId, StockCheckFails);

        assertThatThrownBy(() -> warehouse.isInStock(shipmentId, shoes)).isInstanceOf(IllegalStateException.class);
        assertThat(warehouse.isInStock(otherShipmentId, shoes)).isTrue();
    }

    @Test
    public void aFailingStockCheckForACustomerFailsOnlyTheReservationsMadeForThatCustomer() {
        warehouse.switchOnForCustomer(customer, StockCheckFails);

        try (var _ = context.forCustomer(customer)) {
            assertThatThrownBy(() -> warehouse.isInStock(shipmentId, shoes)).isInstanceOf(IllegalStateException.class);
        }
        try (var _ = context.forCustomer(otherCustomer)) {
            assertThat(warehouse.isInStock(otherShipmentId, shoes)).isTrue();
        }
        assertThat(warehouse.isInStock(otherShipmentId, shoes)).isTrue();
    }

    @Test
    public void switchingACustomersFaultOffRestoresTheNormalAnswer() {
        warehouse.switchOnForCustomer(customer, StockCheckFails);
        warehouse.switchOffForCustomer(customer, StockCheckFails);

        try (var _ = context.forCustomer(customer)) {
            assertThat(warehouse.isInStock(shipmentId, shoes)).isTrue();
        }
        assertThat(warehouse.isOnForCustomer(customer, StockCheckFails)).isFalse();
    }

    @Test
    public void aProductOutOfStockAnswersOutOfStock() {
        warehouse.stock(shoes.productId(), false);

        assertThat(warehouse.isInStock(shipmentId, shoes)).isFalse();
        assertThat(warehouse.isInStock(shipmentId, shirt)).isTrue();
    }

    @Test
    public void switchingAFaultOffRestoresTheNormalAnswer() {
        warehouse.switchOn(shipmentId, StockCheckFails);
        warehouse.switchOn(shipmentId, Unreachable);
        warehouse.switchOff(shipmentId, StockCheckFails);
        warehouse.switchOff(shipmentId, Unreachable);

        assertThat(warehouse.isInStock(shipmentId, shoes)).isTrue();
        warehouse.request(shipmentId, new Shipment.ProductItem[] {shoes});
        assertThat(warehouse.find(shipmentId)).isPresent();
    }

    @Test
    public void theWarehouseRecordsEachRequestOfAShipment() {
        warehouse.isInStock(shipmentId, shoes);
        warehouse.request(shipmentId, new Shipment.ProductItem[] {shoes, shirt});
        warehouse.isInStock(otherShipmentId, shirt);

        assertThat(warehouse.requestsFor(shipmentId))
                .containsExactly(
                        "stock-check:%s".formatted(shoes.productId()),
                        "request:2x%s,1x%s".formatted(shoes.productId(), shirt.productId()));
        assertThat(warehouse.requestsFor(otherShipmentId))
                .containsExactly("stock-check:%s".formatted(shirt.productId()));
    }

    @Test
    public void theCommandsOfAPackageAreSentForTheCustomerWhoseRequestAskedForIt() {
        var customersOfTheCommands = new CopyOnWriteArrayList<Optional<String>>();
        var bus = new DirectMessageBus();
        bus.use(envelope -> customersOfTheCommands.add(context.customerId()));
        var warehouse = new SandboxWarehouse(bus, context, Set.of());

        try (var _ = context.forCustomer(customer)) {
            warehouse.request(shipmentId, new Shipment.ProductItem[] {shoes});
        }
        try (var _ = context.forCustomer(otherCustomer)) {
            warehouse.request(otherShipmentId, new Shipment.ProductItem[] {shirt});
        }
        warehouse.send(shipmentId);
        warehouse.deliver(shipmentId);
        warehouse.reject(otherShipmentId);

        assertThat(customersOfTheCommands)
                .containsExactly(Optional.of(customer), Optional.of(customer), Optional.of(otherCustomer));
    }

    @Test
    public void aWarehouseThatSendsTooLongTrackingNumbersForACustomerDoesItOnlyForThatCustomersPackages() {
        var sent = new CopyOnWriteArrayList<ConfirmPackageSent>();
        var bus = new DirectMessageBus();
        bus.use(envelope -> {
            if (envelope.message() instanceof ConfirmPackageSent confirmed) sent.add(confirmed);
        });
        var warehouse = new SandboxWarehouse(bus, context, Set.of());
        warehouse.switchOnForCustomer(customer, TooLongTrackingNumbers);

        try (var _ = context.forCustomer(customer)) {
            warehouse.request(shipmentId, new Shipment.ProductItem[] {shoes});
        }
        try (var _ = context.forCustomer(otherCustomer)) {
            warehouse.request(otherShipmentId, new Shipment.ProductItem[] {shirt});
        }
        warehouse.send(shipmentId);
        warehouse.send(otherShipmentId);

        assertThat(sent)
                .extracting(
                        ConfirmPackageSent::shipmentId,
                        confirmed -> confirmed.trackingNumber().length() > 255)
                .containsExactly(tuple(shipmentId, true), tuple(otherShipmentId, false));
    }

    private static Shipment.Id shipment() {
        return new Shipment.Id(Urns.of("ecommerce", "shipment", UUID.randomUUID()));
    }
}
