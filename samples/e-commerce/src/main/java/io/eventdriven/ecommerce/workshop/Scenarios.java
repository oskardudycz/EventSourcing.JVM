package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.workshop.Scenario.Plays.BuysAndPays;
import static io.eventdriven.ecommerce.workshop.Scenario.Plays.BuysPaysAndGetsThePackageSent;
import static io.eventdriven.ecommerce.workshop.Scenario.Plays.BuysPaysAndGetsThePackageSentAndDeliveredAtOnce;
import static io.eventdriven.ecommerce.workshop.Scenario.Plays.CancelsAndThenPays;
import static io.eventdriven.ecommerce.workshop.Scenario.Plays.CancelsRightAfterCheckout;
import static io.eventdriven.ecommerce.workshop.Scenario.Plays.PaysAgainAfterTheCaptureFailed;
import static io.eventdriven.ecommerce.workshop.Scenario.Switch.AlwaysOn;
import static io.eventdriven.ecommerce.workshop.Scenario.Switch.OffAtStart;
import static io.eventdriven.ecommerce.workshop.Scenario.Switch.OnAtStart;

import io.eventdriven.core.configuration.Settings;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailEveryWrite;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailOnceAfterHandling;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.SlowWrite;
import io.eventdriven.core.messaging.faults.MessageFaults.Delay;
import io.eventdriven.core.messaging.faults.MessageFaults.DeliverTwice;
import io.eventdriven.core.messaging.faults.MessageFaults.FailEveryPublish;
import io.eventdriven.core.messaging.faults.MessageFaults.MessageMatch;
import io.eventdriven.core.messaging.faults.MessageFaults.RemoveTraceContext;
import io.eventdriven.core.messaging.faults.MessageFaults.SlowHandling;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderConfirmed;
import io.eventdriven.ecommerce.orders.OrderEvent.OrderPaymentCaptured;
import io.eventdriven.ecommerce.payments.PaymentEvent;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import io.eventdriven.ecommerce.shipments.external.ShipmentExternalEvent.StockReserved;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.AtThePaymentProvider;
import io.eventdriven.ecommerce.workshop.Scenario.AtTheWarehouse;
import io.eventdriven.ecommerce.workshop.Scenario.InTheStore;
import io.eventdriven.ecommerce.workshop.Scenario.NamedCustomer;
import io.eventdriven.ecommerce.workshop.Scenario.OnTheBus;
import io.eventdriven.ecommerce.workshop.Scenario.ScenarioFault;
import java.time.Duration;
import java.util.List;

public final class Scenarios {
    private static final Duration first = Duration.ofSeconds(30);
    private static final Duration second = Duration.ofSeconds(90);
    private static final Duration third = Duration.ofMinutes(3);

    private static final NamedCustomer ben =
            NamedCustomer.of("Ben", "de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer chloe =
            NamedCustomer.of("Chloe", "38175f0f-7049-4aba-8680-f257beb0ac19", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer dan =
            NamedCustomer.of("Dan", "91f764fc-d6d1-4d77-8778-cea8806936de", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer eva =
            NamedCustomer.of("Eva", "3226d3c1-81d0-41bf-b7af-72f0adbfef2b", second, BuysAndPays);
    private static final NamedCustomer finn = NamedCustomer.of(
                    "Finn", "d71184be-e623-4535-a812-00c73266270d", third, BuysPaysAndGetsThePackageSent)
            .buyingAgainEvery(Duration.ofMinutes(2));
    private static final NamedCustomer gaby =
            NamedCustomer.of("Gaby", "b6f6dfed-a0fc-4fb6-aaad-599ecb433e33", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer hugo =
            NamedCustomer.of("Hugo", "b771d6a4-b683-4363-ab75-ae7b91f6ee07", second, CancelsAndThenPays);
    private static final NamedCustomer ivy = NamedCustomer.of(
            "Ivy", "ff6931a0-ff53-4a19-bd5d-fa442a513694", Duration.ofMinutes(2), CancelsRightAfterCheckout);
    private static final NamedCustomer igor = NamedCustomer.of(
                    "Igor",
                    "6594af4d-f9bc-458b-ae0b-c8de908216fd",
                    third,
                    BuysPaysAndGetsThePackageSentAndDeliveredAtOnce)
            .buyingAgainEvery(Duration.ofMinutes(2));
    private static final NamedCustomer jan =
            NamedCustomer.of("Jan", "010a7697-6b41-40a7-a9e3-068fc7493659", first, PaysAgainAfterTheCaptureFailed);
    private static final NamedCustomer jo = NamedCustomer.of(
            "Jo", "61e49aa7-8973-4246-b423-213ff5fd54f0", Duration.ofMinutes(1), BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer kim =
            NamedCustomer.of("Kim", "9029ded1-e860-4ddc-8282-8781e931659e", second, BuysAndPays);
    private static final NamedCustomer mia =
            NamedCustomer.of("Mia", "29179c4f-3199-4c7e-ad76-721b83dba80d", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer noah =
            NamedCustomer.of("Noah", "fcdeb9f9-aa91-4343-b793-0c987cc76263", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer olga =
            NamedCustomer.of("Olga", "6bc99d76-9846-45b1-8ed1-d133e64c4386", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer pia =
            NamedCustomer.of("Pia", "9642cfff-b884-4dad-994d-4f7bad826f22", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer quinn =
            NamedCustomer.of("Quinn", "9c16a4bd-9c50-46da-8269-03392c1112a4", first, BuysPaysAndGetsThePackageSent);
    private static final NamedCustomer lea =
            NamedCustomer.of("Lea", "f098c4f2-63e1-4f74-b214-bc8075a635b9", first, BuysPaysAndGetsThePackageSent);

    private static List<Scenario> scenarios(FaultTimings timings) {
        return List.of(
                new Scenario("tools", List.of(), List.of()),
                new Scenario(
                        "observability",
                        List.of(ben),
                        List.of(paymentAnswersLoseTheirTraceContext("ben-payment-answers", ben))),
                new Scenario(
                        "idempotency",
                        List.of(chloe),
                        List.of(paymentAuthorizedDeliveredTwice("chloe-authorized", chloe))),
                new Scenario(
                        "delivery-guarantees",
                        List.of(dan, eva, finn),
                        List.of(
                                new ScenarioFault(
                                        "dan-payments-external-fails-once",
                                        "The transaction of payments-external fails once for Dan's authorization",
                                        AlwaysOn,
                                        new InTheStore(new FailOnceAfterHandling(EventMatch.of(
                                                "payments-external",
                                                PaymentEvent.PaymentAuthorized.class,
                                                idOf(dan))))),
                                new ScenarioFault(
                                        "broker-unreachable",
                                        "The message broker is unreachable for 2 minutes",
                                        OffAtStart,
                                        new OnTheBus(new FailEveryPublish(
                                                MessageMatch.everyMessage(), Duration.ofMinutes(2)))),
                                new ScenarioFault(
                                        "eva-stock-check-fails",
                                        "The warehouse's stock check fails for Eva",
                                        OnAtStart,
                                        new AtTheWarehouse(idOf(eva), SandboxWarehouse.Fault.StockCheckFails)),
                                orderStatusWriteFails("finn-order-status-write-fails", OffAtStart, finn))),
                new Scenario("concurrency-and-consistency", List.of(), List.of()).offeringTheSlowView(),
                new Scenario(
                                "ordering",
                                List.of(gaby, hugo, ivy, igor),
                                List.of(
                                        stockReservedDelayed("gaby-stock-reserved-delayed", gaby, timings),
                                        stockReservedDelayed("ivy-stock-reserved-delayed", ivy, timings),
                                        new ScenarioFault(
                                                "igor-confirm-package-sent-slow",
                                                "Handling Igor's ConfirmPackageSent is slow",
                                                AlwaysOn,
                                                new OnTheBus(new SlowHandling(
                                                        MessageMatch.of(ConfirmPackageSent.class, idOf(igor)),
                                                        timings.slowSend())))))
                        .offeringTwoConsumersPerQueue()
                        .rollingBackAnAppendEveryMinute(),
                new Scenario(
                        "compensation-and-deadlines",
                        List.of(jan, jo, kim),
                        List.of(
                                firstCaptureRefused("jan-first-capture-refused", jan),
                                firstCaptureRefused("jo-first-capture-refused", jo))),
                new Scenario("tests", List.of(), List.of()),
                new Scenario(
                        "incident-01",
                        List.of(mia),
                        List.of(paymentAnswersLoseTheirTraceContext("mia-payment-answers", mia))),
                new Scenario(
                        "incident-02",
                        List.of(noah),
                        List.of(paymentAuthorizedDeliveredTwice("noah-authorized", noah))),
                new Scenario(
                        "incident-03",
                        List.of(olga),
                        List.of(orderStatusWriteFails("olga-order-status-write-fails", AlwaysOn, olga))),
                new Scenario(
                        "incident-04",
                        List.of(pia),
                        List.of(new ScenarioFault(
                                "pia-order-status-write-slow",
                                "Writing Pia's order statuses is slow",
                                AlwaysOn,
                                new InTheStore(slowOrderStatuses(idOf(pia), timings.slowWrite()))))),
                new Scenario(
                        "incident-05",
                        List.of(quinn),
                        List.of(firstCaptureRefused("quinn-first-capture-refused", quinn))),
                new Scenario(
                        "incident-06",
                        List.of(lea),
                        List.of(new ScenarioFault(
                                "lea-capture-fails-once",
                                "The transaction of every subscription that handles Lea's capture fails once",
                                AlwaysOn,
                                new InTheStore(new FailOnceAfterHandling(
                                        EventMatch.inEverySubscription(OrderPaymentCaptured.class, idOf(lea))))))));
    }

    private Scenarios() {}

    public static Scenario named(String name) {
        return named(name, FaultTimings.noFaults());
    }

    public static Scenario named(String name, FaultTimings timings) {
        var all = scenarios(timings);

        return all.stream()
                .filter(scenario -> scenario.name().equals(name))
                .findFirst()
                .orElseThrow(() -> Settings.unknownValue(
                        "workshop.scenario",
                        name,
                        all.stream().map(Scenario::name).toArray(String[]::new)));
    }

    public static SlowWrite slowOrderStatuses(String customerId, Duration by) {
        return new SlowWrite(EventMatch.of("order-statuses", Object.class, customerId), by);
    }

    private static ScenarioFault stockReservedDelayed(String id, NamedCustomer customer, FaultTimings timings) {
        return new ScenarioFault(
                id,
                "%s's StockReserved comes late".formatted(customer.name()),
                AlwaysOn,
                new OnTheBus(
                        new Delay(MessageMatch.of(StockReserved.class, idOf(customer)), timings.stockReservedDelay())));
    }

    private static ScenarioFault paymentAnswersLoseTheirTraceContext(String id, NamedCustomer customer) {
        return new ScenarioFault(
                id,
                "%s's payment answers go out without traceparent".formatted(customer.name()),
                AlwaysOn,
                new OnTheBus(new RemoveTraceContext(MessageMatch.of(PaymentExternalEvent.class, idOf(customer)))));
    }

    private static ScenarioFault paymentAuthorizedDeliveredTwice(String id, NamedCustomer customer) {
        return new ScenarioFault(
                id,
                "%s's PaymentAuthorized is delivered twice".formatted(customer.name()),
                AlwaysOn,
                new OnTheBus(new DeliverTwice(
                        MessageMatch.of(PaymentExternalEvent.PaymentAuthorized.class, idOf(customer)))));
    }

    private static ScenarioFault orderStatusWriteFails(String id, Scenario.Switch when, NamedCustomer customer) {
        return new ScenarioFault(
                id,
                "Writing %s's confirmed order to the order statuses fails".formatted(customer.name()),
                when,
                new InTheStore(
                        new FailEveryWrite(EventMatch.of("order-statuses", OrderConfirmed.class, idOf(customer)))));
    }

    private static ScenarioFault firstCaptureRefused(String id, NamedCustomer customer) {
        return new ScenarioFault(
                id,
                "The payment provider refuses %s's first capture".formatted(customer.name()),
                AlwaysOn,
                new AtThePaymentProvider(idOf(customer), SandboxPaymentGateway.Fault.RefuseTheFirstCapture));
    }

    private static String idOf(NamedCustomer customer) {
        return customer.id().toString();
    }
}
