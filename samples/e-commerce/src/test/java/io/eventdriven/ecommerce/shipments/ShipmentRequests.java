package io.eventdriven.ecommerce.shipments;

import static io.eventdriven.testing.api.ApiE2ESpecification.publish;

import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.DeliverPackage;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.RejectFulfillment;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import java.util.UUID;
import org.springframework.http.MediaType;

public final class ShipmentRequests {
    private ShipmentRequests() {}

    public static final String warehouse = "/sandbox/warehouse";
    public static final String carrier = SandboxWarehouse.carrier;
    public static final String trackingNumber = "SBX0123456789";

    public static String packageAction(Order.Id orderId, String action) {
        return "%s/shipments/%s/%s".formatted(warehouse, orderId.tail(), action);
    }

    public static TestRequest warehousePage() {
        return request -> request.get().uri(warehouse);
    }

    public static TestRequest markInStock(UUID productId, boolean inStock) {
        return request -> request.post()
                .uri(warehouse + "/products/{productId}/stock", productId)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("inStock=" + inStock);
    }

    public static TestRequest sendPackage(Order.Id orderId) {
        return request -> request.post().uri(packageAction(orderId, "send"));
    }

    public static TestRequest rejectPackage(Order.Id orderId) {
        return request -> request.post().uri(packageAction(orderId, "reject"));
    }

    public static TestRequest deliverPackage(Order.Id orderId) {
        return request -> request.post().uri(packageAction(orderId, "deliver"));
    }

    public static TestRequest warehouseIsOutOf(UUID productId) {
        return markInStock(productId, false);
    }

    public static TestRequest warehouseIsUnreachableFor(Shipment.Id shipmentId) {
        return switchShipmentFault(shipmentId, SandboxWarehouse.Fault.Unreachable, true);
    }

    public static TestRequest stockCheckFailsFor(Shipment.Id shipmentId) {
        return switchShipmentFault(shipmentId, SandboxWarehouse.Fault.StockCheckFails, true);
    }

    public static TestRequest switchShipmentFault(Shipment.Id shipmentId, SandboxWarehouse.Fault fault, boolean on) {
        return request -> request.post()
                .uri(warehouse + "/shipments/{shipmentTail}/faults/{fault}", shipmentId.tail(), fault)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }

    public static TestStep warehouseSendsThePackage(Shipment.Id shipmentId) {
        return publish(new ConfirmPackageSent(shipmentId, carrier, trackingNumber));
    }

    public static TestStep warehouseRejectsTheRequest(Shipment.Id shipmentId) {
        return publish(new RejectFulfillment(shipmentId));
    }

    public static TestStep warehouseDeliversThePackage(Shipment.Id shipmentId) {
        return publish(new DeliverPackage(shipmentId));
    }
}
