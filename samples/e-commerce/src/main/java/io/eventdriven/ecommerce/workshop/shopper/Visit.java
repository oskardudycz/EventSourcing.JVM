package io.eventdriven.ecommerce.workshop.shopper;

import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.ecommerce.workshop.shopper.ShopClient.Answer;
import io.eventdriven.ecommerce.workshop.shopper.Shopper.Goal;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class Visit {
    private enum Step {
        LogIn,
        AddProduct,
        CheckOut,
        WaitForOrder,
        OpenCheckout,
        CancelBeforePaying,
        Pay,
        DecidePackage,
        WaitForPaymentRetry,
        RetryPayment,
        WaitForRetriedPayment,
        Done
    }

    private static final Logger logger = LoggerFactory.getLogger(Visit.class);
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final String cardThatPays = "4242 4242 4242 4242";
    private static final String cardThatIsDeclined = "4000 0000 0000 0002";
    private static final Duration firstRetry = Duration.ofSeconds(1);
    private static final Duration longestRetry = Duration.ofSeconds(30);
    private static final Duration patience = Duration.ofMinutes(20);

    private final ShopClient shop;
    private final String name;
    private final boolean named;
    private final Goal goal;
    private final UUID productId;
    private final Instant giveUpAt;
    private Step step = Step.LogIn;
    private Instant nextAt;
    private int retries;
    private @Nullable UUID customerId;
    private @Nullable String cartVersion;
    private @Nullable String orderTail;
    private @Nullable String paymentTail;
    private @Nullable String sessionId;
    private boolean paidOnce;
    private boolean failed;

    Visit(ShopClient shop, String name, boolean named, Goal goal, UUID productId, Instant startAt) {
        this.shop = shop;
        this.name = name;
        this.named = named;
        this.goal = goal;
        this.productId = productId;
        this.nextAt = startAt;
        this.giveUpAt = startAt.plus(patience);
    }

    String name() {
        return name;
    }

    Goal goal() {
        return goal;
    }

    @Nullable UUID customerId() {
        return customerId;
    }

    @Nullable String orderTail() {
        return orderTail;
    }

    boolean isDueAt(Instant now) {
        return step != Step.Done && !now.isBefore(nextAt);
    }

    boolean isOver() {
        return step == Step.Done;
    }

    void stop() {
        step = Step.Done;
    }

    void fail() {
        failed = true;
        stop();
    }

    boolean hasFailed() {
        return failed;
    }

    boolean hasCheckedOut() {
        return orderTail != null;
    }

    void act(Instant now) {
        if (now.isAfter(giveUpAt)) {
            logger.info("{} stopped waiting at step {}", name, step);
            stop();
            return;
        }

        try {
            var done = switch (step) {
                case LogIn -> logIn();
                case AddProduct -> addProduct();
                case CheckOut -> checkOut();
                case WaitForOrder -> waitForOrder();
                case OpenCheckout -> openCheckout();
                case CancelBeforePaying -> cancelBeforePaying();
                case Pay -> pay();
                case DecidePackage -> decidePackage();
                case WaitForPaymentRetry -> waitForPaymentRetry();
                case RetryPayment -> retryPayment();
                case WaitForRetriedPayment -> waitForRetriedPayment();
                case Done -> true;
            };

            if (done) {
                retries = 0;
                nextAt = now;
            } else retryLater(now);
        } catch (UncheckedIOException unreachable) {
            logger.info("{} couldn't reach the shop: {}", name, unreachable.getMessage());
            retryLater(now);
        }
    }

    private void retryLater(Instant now) {
        var delay = firstRetry.multipliedBy(1L << Math.min(retries, 5));
        nextAt = now.plus(delay.compareTo(longestRetry) > 0 ? longestRetry : delay);
        retries++;
    }

    private boolean logIn() {
        var answer = named
                ? shop.postForm("/shop/named-customers/login", Map.of("name", name))
                : shop.postForm("/shop/login", Map.of("name", name));
        if (answer.status() == 503) return false;
        expect(answer, 302, 303);

        var path = answer.location().orElseThrow().replaceFirst("^https?://[^/]+", "");
        customerId = UUID.fromString(path.split("/")[3]);
        return moveTo(Step.AddProduct);
    }

    private boolean addProduct() {
        var answer = shop.postJson(
                "/customers/%s/shopping-carts/current/product-items".formatted(customerId),
                "{\"productId\":\"%s\",\"quantity\":1}".formatted(productId));
        if (isNotReadyYet(answer)) return false;
        expect(answer, 200);

        cartVersion = answer.eTag().orElseThrow();
        return moveTo(Step.CheckOut);
    }

    private boolean checkOut() {
        var answer = shop.post(
                "/customers/%s/shopping-carts/current/checkout".formatted(customerId), Map.of("If-Match", cartVersion));
        if (isNotReadyYet(answer)) return false;
        if (answer.status() == 409 || answer.status() == 412) {
            cartVersion = shop.get("/customers/%s/shopping-carts/current".formatted(customerId))
                    .eTag()
                    .orElse(cartVersion);
            return false;
        }
        expect(answer, 202);

        var location = answer.location().orElseThrow();
        orderTail = location.substring(location.lastIndexOf('/') + 1);
        logger.info("{} checked out order {} to end with {}", name, orderTail, goal);
        return moveTo(Step.WaitForOrder);
    }

    private boolean waitForOrder() {
        var order = order();
        if (order == null) return false;

        if (goal == Goal.OutOfStockCanceled) {
            if (!order.path("progress").asString().equals("OutOfStock")) return false;

            expect(shop.post(orderPath() + "/cancel", Map.of()), 202);
            return moveTo(Step.Done);
        }

        if (goal == Goal.CanceledRightAfterCheckout) {
            expect(shop.post(orderPath() + "/cancel", Map.of()), 202);
            return moveTo(Step.Done);
        }

        paymentTail = Urns.tailOf(order.path("paymentId").asString());
        return moveTo(Step.OpenCheckout);
    }

    private boolean openCheckout() {
        var answer = shop.post(orderPath() + "/payments/%s/checkout-session".formatted(paymentTail), Map.of());
        if (isNotReadyYet(answer)) return false;
        expect(answer, 303);

        var location = answer.location().orElseThrow();
        sessionId = location.substring(location.lastIndexOf('/') + 1);
        return moveTo(goal == Goal.CanceledThenPaid && !paidOnce ? Step.CancelBeforePaying : Step.Pay);
    }

    private boolean cancelBeforePaying() {
        var answer = shop.post(orderPath() + "/cancel", Map.of());
        if (isNotReadyYet(answer)) return false;
        expect(answer, 202);

        return moveTo(Step.Pay);
    }

    private boolean pay() {
        var card = goal == Goal.CardDeclined ? cardThatIsDeclined : cardThatPays;
        var answer = shop.postForm("/sandbox/checkout/" + sessionId, Map.of("cardNumber", card));
        if (isNotReadyYet(answer)) return false;
        expect(answer, goal == Goal.CardDeclined ? 200 : 303);

        if (paidOnce) return moveTo(Step.Done);
        paidOnce = true;

        return moveTo(
                switch (goal) {
                    case PackageSent, PackageRejected, PaidAgainAfterTheCaptureFailed, PackageSentAndDeliveredAtOnce ->
                        Step.DecidePackage;
                    default -> Step.Done;
                });
    }

    private boolean decidePackage() {
        var decision = goal == Goal.PackageRejected ? "reject" : "send";
        var answer = shop.post("/sandbox/warehouse/shipments/%s/%s".formatted(orderTail, decision), Map.of());
        if (isNotReadyYet(answer)) return false;
        expect(answer, 303);

        if (goal == Goal.PackageSentAndDeliveredAtOnce) {
            var delivered = shop.post("/sandbox/warehouse/shipments/%s/deliver".formatted(orderTail), Map.of());
            expect(delivered, 303);
        }

        return moveTo(goal == Goal.PaidAgainAfterTheCaptureFailed ? Step.WaitForPaymentRetry : Step.Done);
    }

    private boolean waitForPaymentRetry() {
        var order = order();
        if (order == null) return false;

        for (var action : order.path("actions"))
            if (action.asString().equals("RetryPayment")) return moveTo(Step.RetryPayment);

        return false;
    }

    private boolean retryPayment() {
        var answer = shop.post(orderPath() + "/retry-payment", Map.of());
        if (isNotReadyYet(answer)) return false;
        expect(answer, 202);

        return moveTo(Step.WaitForRetriedPayment);
    }

    private boolean waitForRetriedPayment() {
        var order = order();
        if (order == null) return false;

        var retried = Urns.tailOf(order.path("paymentId").asString());
        if (retried.equals(paymentTail)) return false;

        paymentTail = retried;
        return moveTo(Step.OpenCheckout);
    }

    private @Nullable JsonNode order() {
        var answer = shop.get(orderPath());
        if (isNotReadyYet(answer)) return null;
        expect(answer, 200);

        return json.readTree(answer.body());
    }

    private String orderPath() {
        return "/customers/%s/orders/%s".formatted(customerId, orderTail);
    }

    private boolean moveTo(Step next) {
        step = next;
        return true;
    }

    private static boolean isNotReadyYet(Answer answer) {
        return answer.status() == 404 || answer.status() == 503;
    }

    private void expect(Answer answer, int... statuses) {
        for (var status : statuses) if (answer.status() == status) return;

        throw new IllegalStateException(
                "%s got %d at step %s: %s".formatted(name, answer.status(), step, answer.body()));
    }
}
