package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.shipments.ShipmentRequests.deliverPackage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.switchTwoConsumersPerQueue;
import static io.eventdriven.testing.messaging.HeldMessages.theHandlerIsHeld;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.testing.TestDatabases;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@DirtiesContext
public class OrderingOnRabbitMQScenarioTests extends ScenarioSpecification {
    private static final Scenario scenario = Scenarios.named("ordering");
    private static final Scenario.NamedCustomer igor = scenario.customer("Igor").orElseThrow();

    @DynamicPropertySource
    static void rabbitMQ(DynamicPropertyRegistry registry) {
        registry.add("messaging.bus", () -> "rabbitmq");
        TestDatabases.addRabbitMQ(registry, TestDatabases.rabbitMQ());
    }

    private final TestStep workshopRuns = theWorkshopRuns("ordering");

    @Autowired
    private FaultTimings timings;

    @Autowired
    private SandboxWarehouse warehouse;

    @AfterEach
    void goBackToOneConsumerPerQueue() {
        if (faultyBus.consumersPerQueue() == 2) faultyBus.consumersPerQueue(1);
    }

    @Test
    public void twoConsumersPerQueueStillCompleteAPurchase() {
        var purchase = anotherCustomersPurchase();
        var paidWithTwoConsumers = scenario(workshopRuns, switchTwoConsumersPerQueue(true), purchase.completed());

        given(paidWithTwoConsumers).when(deliverPackage(purchase.orderId())).then(outcome -> {
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(
                            () -> assertThat(typesOf(streamOf(purchase.streams().get(3))))
                                    .contains("PackageWasSent"));
            assertThat(typesOf(streamOf(purchase.streams().get(1)))).contains("OrderConfirmed");
        });
    }

    @Test
    public void igorsDeliveryIsHandledAfterTheSlowSendAndBeforeTheMessagesBehindItWithOneConsumer() {
        var igorsPurchase = purchaseOf(igor);
        var anotherPurchase = anotherCustomersPurchase();
        var paidOrders = scenario(workshopRuns, igorsPurchase.paid(), anotherPurchase.paid());
        var igorsPackageSentAndDelivered = scenario(
                paidOrders,
                sendPackage(igorsPurchase.orderId()),
                deliverPackage(igorsPurchase.orderId()),
                sendPackage(anotherPurchase.orderId()),
                theHandlerIsHeld(faultyBus));

        given(igorsPackageSentAndDelivered)
                .when(time.passes(timings.slowSend()))
                .then(outcome -> {
                    var igors = streamOf(igorsPurchase.streams().get(3));
                    var others = streamOf(anotherPurchase.streams().get(3));

                    assertThat(typesOf(igors)).endsWith("PackageWasSent", "PackageWasDelivered");
                    assertThat(typesOf(others)).contains("PackageWasSent");
                });
    }

    @Test
    public void igorsDeliveryIsLostWithTwoConsumers() {
        var igorsPurchase = purchaseOf(igor);
        var paidWithTwoConsumers = scenario(workshopRuns, switchTwoConsumersPerQueue(true), igorsPurchase.paid());
        var igorsPackageSentAndDelivered = scenario(
                paidWithTwoConsumers,
                sendPackage(igorsPurchase.orderId()),
                deliverPackage(igorsPurchase.orderId()),
                theHandlerIsHeld(faultyBus));

        given(igorsPackageSentAndDelivered)
                .when(time.passes(timings.slowSend()))
                .then(outcome -> {
                    await().atMost(Duration.ofSeconds(30))
                            .untilAsserted(() -> assertThat(typesOf(
                                            streamOf(igorsPurchase.streams().get(3))))
                                    .endsWith("PackageWasSent"));
                    assertThat(typesOf(streamOf(igorsPurchase.streams().get(3))))
                            .doesNotContain("PackageWasDelivered");
                    assertThat(warehouse.find(igorsPurchase.shipmentId()))
                            .hasValueSatisfying(
                                    pack -> assertThat(pack.status()).isEqualTo(SandboxWarehouse.Status.Delivered));
                    assertThat(endOf(spanNamed(igorsPurchase, "handle DeliverPackage")))
                            .isBefore(endOf(spanNamed(igorsPurchase, "handle ConfirmPackageSent")));
                    assertThat(commandVersions(igorsPurchase, "DeliverPackage"))
                            .allSatisfy(
                                    versions -> assertThat(versions.getKey()).isEqualTo(versions.getValue()));
                    assertThat(meters.find("messaging.dead_lettered").counters())
                            .isEmpty();
                });
    }

    private List<Map.Entry<String, String>> commandVersions(Purchase purchase, String commandType) {
        return spans.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals("command.handle"))
                .filter(span -> commandType.equals(attribute(span, "eventdriven.command.type")))
                .filter(span -> purchase.streams().get(3).equals(attribute(span, "eventdriven.stream.name")))
                .map(span -> Map.entry(
                        String.valueOf(attribute(span, "eventdriven.stream.version.before")),
                        String.valueOf(attribute(span, "eventdriven.stream.version.after"))))
                .toList();
    }
}
