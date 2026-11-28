package io.eventdriven.ecommerce.payments.sandbox;

import static io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import static io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentCapture;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentGateway;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.Supplier;

// Stands in for the provider: it serves its own checkout page and sends the commands that the
// provider's webhooks would cause. A fault switched on for a payment makes its calls fail.
public class SandboxPaymentGateway implements PaymentGateway {
    public enum Outcome {
        Paid,
        Declined,
        Expired,
        UnknownCard
    }

    public enum Fault {
        RefuseTheFirstCapture,
        Unreachable,
        RefuseEverythingAfterAuthorizing
    }

    public record PaymentCalls(Payment.Id paymentId, List<String> calls, Set<Fault> faults) {}

    public record Session(
            String id,
            Payment.Id paymentId,
            double amount,
            URI successUrl,
            URI cancelUrl,
            OffsetDateTime expiresAt,
            boolean expired) {}

    private static final String successCard = "4242424242424242";
    private static final String declinedCard = "4000000000000002";

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<Payment.Id, List<String>> calls = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<Payment.Id, Set<Fault>> faults = new ConcurrentHashMap<>();
    private final Map<String, Set<Fault>> customerFaults = new ConcurrentHashMap<>();
    private final MessageBus messageBus;
    private final MessageContext context;
    private final Supplier<OffsetDateTime> now;
    private final Duration authorizationHold;

    public SandboxPaymentGateway(
            MessageBus messageBus, MessageContext context, Supplier<OffsetDateTime> now, Duration authorizationHold) {
        this.messageBus = messageBus;
        this.context = context;
        this.now = now;
        this.authorizationHold = authorizationHold;
    }

    @Override
    public PaymentGateway.CheckoutSession createCheckoutSession(
            Payment.Id paymentId, double amount, URI successUrl, URI cancelUrl, OffsetDateTime expiresAt) {
        record(paymentId, "checkout-session:%s:%s:%s:%s".formatted(amount, successUrl, cancelUrl, expiresAt));
        failIf(paymentId, has(paymentId, Fault.Unreachable));

        var id = paymentId.tail();
        sessions.put(id, new Session(id, paymentId, amount, successUrl, cancelUrl, expiresAt, false));

        return new PaymentGateway.CheckoutSession(URI.create("/sandbox/checkout/" + id), expiresAt);
    }

    @Override
    public void expireCheckoutSession(Payment.Id paymentId) {
        record(paymentId, "expire-checkout-session");
        failIf(paymentId, has(paymentId, Fault.Unreachable) || has(paymentId, Fault.RefuseEverythingAfterAuthorizing));

        sessions.replaceAll((id, session) -> session.paymentId().equals(paymentId)
                ? new Session(
                        id,
                        paymentId,
                        session.amount(),
                        session.successUrl(),
                        session.cancelUrl(),
                        session.expiresAt(),
                        true)
                : session);
    }

    @Override
    public void capture(Payment.Id paymentId, double amount) {
        record(paymentId, "capture:%s".formatted(amount));
        failIf(
                paymentId,
                has(paymentId, Fault.Unreachable)
                        || has(paymentId, Fault.RefuseEverythingAfterAuthorizing)
                        || faultsFor(paymentId).remove(Fault.RefuseTheFirstCapture)
                        || ofTheCurrentCustomer(faults -> faults.remove(Fault.RefuseTheFirstCapture)));

        messageBus.publish(List.of(new ConfirmPaymentCapture(paymentId)));
    }

    @Override
    public void cancel(Payment.Id paymentId) {
        record(paymentId, "cancel");
        failIf(paymentId, has(paymentId, Fault.Unreachable) || has(paymentId, Fault.RefuseEverythingAfterAuthorizing));
    }

    public void switchOn(Payment.Id paymentId, Fault fault) {
        faultsFor(paymentId).add(fault);
    }

    public void switchOff(Payment.Id paymentId, Fault fault) {
        faultsFor(paymentId).remove(fault);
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

    public Set<Fault> faultsOf(Payment.Id paymentId) {
        return Set.copyOf(faultsFor(paymentId));
    }

    public List<String> callsFor(Payment.Id paymentId) {
        return List.copyOf(calls.getOrDefault(paymentId, List.of()));
    }

    public List<PaymentCalls> payments() {
        synchronized (calls) {
            return calls.keySet().stream()
                    .map(paymentId -> new PaymentCalls(paymentId, callsFor(paymentId), faultsOf(paymentId)))
                    .toList()
                    .reversed();
        }
    }

    public Optional<Session> session(String id) {
        return Optional.ofNullable(sessions.get(id));
    }

    private void record(Payment.Id paymentId, String call) {
        calls.computeIfAbsent(paymentId, id -> new CopyOnWriteArrayList<>()).add(call);
    }

    private Set<Fault> faultsFor(Payment.Id paymentId) {
        return faults.computeIfAbsent(paymentId, id -> ConcurrentHashMap.newKeySet());
    }

    private Set<Fault> faultsOfCustomer(String customerId) {
        return customerFaults.computeIfAbsent(customerId, id -> ConcurrentHashMap.newKeySet());
    }

    private boolean ofTheCurrentCustomer(Predicate<Set<Fault>> check) {
        return context.customerId().map(this::faultsOfCustomer).map(check::test).orElse(false);
    }

    private boolean has(Payment.Id paymentId, Fault fault) {
        return faultsFor(paymentId).contains(fault) || ofTheCurrentCustomer(faults -> faults.contains(fault));
    }

    private static void failIf(Payment.Id paymentId, boolean failing) {
        if (failing)
            throw new IllegalStateException(
                    "The sandbox payment gateway refused the call for payment %s".formatted(paymentId));
    }

    public Outcome pay(Session session, String cardNumber) {
        if (session.expired() || !now.get().isBefore(session.expiresAt())) return Outcome.Expired;

        return switch (cardNumber.replaceAll("\\s", "")) {
            case successCard -> {
                messageBus.publish(List.of(new ConfirmPaymentAuthorization(
                        session.paymentId(), now.get().plus(authorizationHold))));
                yield Outcome.Paid;
            }
            case declinedCard -> Outcome.Declined;
            default -> Outcome.UnknownCard;
        };
    }
}
