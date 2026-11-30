package io.eventdriven.ecommerce.shipments.sandbox;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.DeliverPackage;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.RejectFulfillment;
import io.eventdriven.ecommerce.shipments.fulfillment.FulfillmentService;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Stands in for the warehouse and its fulfillment service. It keeps the stock and the packages it was asked to send,
 * and a person decides on the sandbox warehouse page what happens to each package. A fault switched on for a shipment
 * makes its stock check or its requests fail.
 */
public class SandboxWarehouse implements FulfillmentService {
    public static final String carrier = "Sandbox Express";

    public enum Status {
        Waiting,
        Sent,
        Rejected,
        Delivered
    }

    public enum Fault {
        Unreachable,
        StockCheckFails,
        TooLongTrackingNumbers
    }

    public record Package(
            Shipment.Id shipmentId, Shipment.ProductItem[] productItems, Status status, Instant requestedAt) {}

    public record ShipmentCalls(Shipment.Id shipmentId, List<String> requests, Set<Fault> faults) {}

    private final MessageBus messageBus;
    private final Set<UUID> outOfStock = ConcurrentHashMap.newKeySet();
    private final Map<Shipment.Id, Package> packages = new ConcurrentHashMap<>();
    private final Map<Shipment.Id, List<String>> requests = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<Shipment.Id, Set<Fault>> faults = new ConcurrentHashMap<>();
    private final Map<Shipment.Id, String> customers = new ConcurrentHashMap<>();
    private final Map<String, Set<Fault>> customerFaults = new ConcurrentHashMap<>();
    private final MessageContext context;

    public SandboxWarehouse(MessageBus messageBus, MessageContext context, Set<UUID> outOfStock) {
        this.messageBus = messageBus;
        this.context = context;
        this.outOfStock.addAll(outOfStock);
    }

    public boolean isInStock(Shipment.Id shipmentId, Shipment.ProductItem productItem) {
        record(shipmentId, "stock-check:%s".formatted(productItem.productId()));
        failIf(shipmentId, has(shipmentId, Fault.StockCheckFails));

        return isInStock(productItem.productId());
    }

    public boolean isInStock(UUID productId) {
        return !outOfStock.contains(productId);
    }

    public void stock(UUID productId, boolean inStock) {
        if (inStock) outOfStock.remove(productId);
        else outOfStock.add(productId);
    }

    @Override
    public void request(Shipment.Id shipmentId, Shipment.ProductItem[] productItems) {
        record(
                shipmentId,
                "request:"
                        + Arrays.stream(productItems)
                                .map(item -> "%dx%s".formatted(item.quantity(), item.productId()))
                                .collect(Collectors.joining(",")));
        failIf(shipmentId, has(shipmentId, Fault.Unreachable));

        context.customerId().ifPresent(customerId -> customers.put(shipmentId, customerId));
        packages.putIfAbsent(shipmentId, new Package(shipmentId, productItems, Status.Waiting, Instant.now()));
    }

    public void switchOn(Shipment.Id shipmentId, Fault fault) {
        faultsFor(shipmentId).add(fault);
    }

    public void switchOff(Shipment.Id shipmentId, Fault fault) {
        faultsFor(shipmentId).remove(fault);
    }

    public void switchOnForCustomer(String customerId, Fault fault) {
        faultsOfCustomer(customerId).add(fault);
    }

    public void switchOffForCustomer(String customerId, Fault fault) {
        faultsOfCustomer(customerId).remove(fault);
    }

    public boolean isOnForCustomer(String customerId, Fault fault) {
        return faultsOfCustomer(customerId).contains(fault);
    }

    public Set<Fault> faultsOf(Shipment.Id shipmentId) {
        return Set.copyOf(faultsFor(shipmentId));
    }

    public List<String> requestsFor(Shipment.Id shipmentId) {
        return List.copyOf(requests.getOrDefault(shipmentId, List.of()));
    }

    public List<ShipmentCalls> shipments() {
        synchronized (requests) {
            return requests.keySet().stream()
                    .map(shipmentId -> new ShipmentCalls(shipmentId, requestsFor(shipmentId), faultsOf(shipmentId)))
                    .toList()
                    .reversed();
        }
    }

    public List<Package> packages() {
        return packages.values().stream()
                .sorted(Comparator.comparing(Package::requestedAt).reversed())
                .toList();
    }

    public Optional<Package> find(Shipment.Id shipmentId) {
        return Optional.ofNullable(packages.get(shipmentId));
    }

    public void send(Shipment.Id shipmentId) {
        if (moved(shipmentId, Status.Waiting, Status.Sent)) {
            var trackingNumber =
                    "SBX%010d".formatted(ThreadLocalRandom.current().nextLong(10_000_000_000L));
            if (hasForItsCustomer(shipmentId, Fault.TooLongTrackingNumbers))
                trackingNumber += IntStream.rangeClosed(1, 50)
                        .mapToObj("/HUB%02d"::formatted)
                        .collect(Collectors.joining());
            publishForItsCustomer(shipmentId, new ConfirmPackageSent(shipmentId, carrier, trackingNumber));
        }
    }

    public void reject(Shipment.Id shipmentId) {
        if (moved(shipmentId, Status.Waiting, Status.Rejected))
            publishForItsCustomer(shipmentId, new RejectFulfillment(shipmentId));
    }

    public void deliver(Shipment.Id shipmentId) {
        if (moved(shipmentId, Status.Sent, Status.Delivered))
            publishForItsCustomer(shipmentId, new DeliverPackage(shipmentId));
    }

    private void publishForItsCustomer(Shipment.Id shipmentId, Object command) {
        var customerId = customers.get(shipmentId);

        try (MessageContext.Scope _ = customerId == null ? () -> {} : context.forCustomer(customerId)) {
            messageBus.publish(List.of(command));
        }
    }

    private void record(Shipment.Id shipmentId, String request) {
        requests.computeIfAbsent(shipmentId, id -> new CopyOnWriteArrayList<>()).add(request);
    }

    private Set<Fault> faultsFor(Shipment.Id shipmentId) {
        return faults.computeIfAbsent(shipmentId, id -> ConcurrentHashMap.newKeySet());
    }

    private Set<Fault> faultsOfCustomer(String customerId) {
        return customerFaults.computeIfAbsent(customerId, id -> ConcurrentHashMap.newKeySet());
    }

    private boolean hasForItsCustomer(Shipment.Id shipmentId, Fault fault) {
        var customerId = customers.get(shipmentId);

        return faultsFor(shipmentId).contains(fault)
                || (customerId != null && faultsOfCustomer(customerId).contains(fault));
    }

    private boolean has(Shipment.Id shipmentId, Fault fault) {
        return faultsFor(shipmentId).contains(fault)
                || context.customerId()
                        .map(customerId -> faultsOfCustomer(customerId).contains(fault))
                        .orElse(false);
    }

    private static void failIf(Shipment.Id shipmentId, boolean failing) {
        if (failing)
            throw new IllegalStateException(
                    "The sandbox warehouse refused the request for shipment %s".formatted(shipmentId));
    }

    private boolean moved(Shipment.Id shipmentId, Status from, Status to) {
        var current = packages.get(shipmentId);
        return current != null
                && current.status() == from
                && packages.replace(
                        shipmentId,
                        current,
                        new Package(shipmentId, current.productItems(), to, current.requestedAt()));
    }
}
