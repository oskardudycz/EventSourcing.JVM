package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.orders.OrderRequests.orderPage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOutOnPage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.getCart;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.removeFromCartOnPage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.FOUND;
import static org.springframework.http.HttpStatus.NOT_MODIFIED;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.PRECONDITION_FAILED;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.shop.ShopVisitor;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class ConcurrencyScenarioTests extends ScenarioSpecification {
    private static final String conflicts = "eventdriven.eventstore.append.count";
    private static final Map<String, String> conflict = Map.of("eventdriven.eventstore.append.status", "conflict");

    private final TestStep workshopRuns = theWorkshopRuns("concurrency-and-consistency");

    @Autowired
    private FaultTimings timings;

    private final UUID shoes = UUID.randomUUID();
    private final UUID shirt = UUID.randomUUID();
    private ShopVisitor visitor;

    @BeforeEach
    void openABrowser() {
        visitor = new ShopVisitor(restTestClient);
    }

    @Test
    public void twoTabsShowTheChangedCartMessage() {
        var idaLoggedIn = scenario(workshopRuns, visitor.logsInAs("Ida"));
        var idaWithTwoProducts = scenario(
                idaLoggedIn,
                asVisitor(customerId -> addProductItem(customerId, shoes, 1)),
                asVisitor(customerId -> addProductItem(customerId, shirt, 1)));
        var cartChangedInTheFirstTab =
                scenario(idaWithTwoProducts, asVisitor(customerId -> removeFromCartOnPage(customerId, shoes, 1, 1)));
        var staleCheckoutInTheSecondTab = scenario(cartChangedInTheFirstTab, visitor.checksOutOnTheCartPage(1));

        given(staleCheckoutInTheSecondTab)
                .when(visitor.opensTheCartPage())
                .then(expectResponse(OK, htmlContaining("Your cart has changed. Check it and try again.")));
    }

    @Test
    public void aCheckoutOnAnOldCartVersionCountsOnAppendConflicts() {
        var customerId = UUID.randomUUID();
        var cartWithTwoProducts =
                scenario(workshopRuns, addProductItem(customerId, shoes, 1), addProductItem(customerId, shirt, 1));
        var cartChangedInTheFirstTab = scenario(cartWithTwoProducts, removeFromCartOnPage(customerId, shoes, 1, 1));

        given(cartChangedInTheFirstTab)
                .when(checkOutOnPage(customerId, 1))
                .then(
                        expectResponse(FOUND, redirectsTo("/shop/customers/%s/cart".formatted(customerId))),
                        expectMetric(conflicts, conflict, 1));
    }

    @Test
    public void anAppendConflictLeavesNoGapInTheGlobalPosition() {
        var customerId = UUID.randomUUID();
        var positionBefore = new AtomicReference<Long>();
        var cartWithTwoProducts =
                scenario(workshopRuns, addProductItem(customerId, shoes, 1), addProductItem(customerId, shirt, 1));
        var cartChangedInTheFirstTab = scenario(cartWithTwoProducts, removeFromCartOnPage(customerId, shoes, 1, 1));
        var cartReadyForTheSecondTab =
                scenario(cartChangedInTheFirstTab, (TestAction) () -> positionBefore.set(lastGlobalPosition()));

        given(cartReadyForTheSecondTab)
                .when(checkOutOnPage(customerId, 1))
                .then(outcome -> assertThat(lastGlobalPosition()).isEqualTo(positionBefore.get()));
    }

    @Test
    public void anOldIfMatchAnswers412() {
        var customerId = UUID.randomUUID();
        var cartWithTwoProducts =
                scenario(workshopRuns, addProductItem(customerId, shoes, 1), addProductItem(customerId, shirt, 1));

        given(cartWithTwoProducts)
                .when(attempt(checkOut(customerId, weakETag(0))))
                .then(expectResponse(PRECONDITION_FAILED));
    }

    @Test
    public void theCartsETagShowsTheCurrentVersion() {
        var customerId = UUID.randomUUID();
        var cartWithTwoProducts =
                scenario(workshopRuns, addProductItem(customerId, shoes, 1), addProductItem(customerId, shirt, 1));

        given(cartWithTwoProducts)
                .when(getCart(customerId))
                .then(expectResponse(OK, headers(Map.of("ETag", weakETag(1)))));
    }

    @Test
    public void aViewThatIsBehindAnswers503WithRetryAfter() {
        given(idaCheckedOutWithTheSlowViewOn())
                .when(attempt(asVisitor(customerId -> getOrderStatus(customerId, orderOf(customerId)))))
                .then(expectResponse(SERVICE_UNAVAILABLE, headers(Map.of("Retry-After", "1"))));
    }

    @Test
    public void theOrderIsAnsweredOnceTheViewHasCaughtUp() {
        given(idaCheckedOutWithTheSlowViewOn())
                .when(time.passesUntilNothingIsHeld(timings.slowWrite()))
                .then(outcome -> assertThat(eventsOf(new Purchase(visitor.customerId()), "OrderPlaced"))
                        .hasSize(1));
    }

    @Test
    public void theCaughtUpOrderCarriesAnETag() {
        var viewHasCaughtUp =
                scenario(idaCheckedOutWithTheSlowViewOn(), time.passesUntilNothingIsHeld(timings.slowWrite()));

        given(viewHasCaughtUp)
                .when(asVisitor(customerId -> getOrderStatus(customerId, orderOf(customerId))))
                .then(expectResponse(
                        OK,
                        satisfying(response ->
                                assertThat(response.headers().getETag()).isNotNull())));
    }

    @Test
    public void anUnchangedOrderAnswers304WithTheSameETag() {
        var seenETag = new AtomicReference<String>();
        var viewHasCaughtUp =
                scenario(idaCheckedOutWithTheSlowViewOn(), time.passesUntilNothingIsHeld(timings.slowWrite()));
        var orderSeen = scenario(viewHasCaughtUp, (TestAction) () -> seenETag.set(restTestClient
                .get()
                .uri(
                        "/customers/{c}/orders/{o}",
                        visitor.customerId(),
                        orderOf(visitor.customerId()).tail())
                .exchange()
                .returnResult()
                .getResponseHeaders()
                .getETag()));

        given(orderSeen)
                .when(asVisitor(customerId -> getOrderStatus(customerId, orderOf(customerId), seenETag.get())))
                .then(expectResponse(NOT_MODIFIED));
    }

    @Test
    public void theOrderPageSaysTheOrderIsBeingPlacedAndAsksAgainByItself() {
        given(idaCheckedOutWithTheSlowViewOn())
                .when(asVisitor(customerId -> orderPage(customerId, orderOf(customerId))))
                .then(expectResponse(OK, htmlContaining("Your order is being placed", "hx-trigger=\"every 1s\"")));
    }

    @Test
    public void anotherCustomersOrderIsNotPlacedWhileIdasWriteIsHeld() {
        var otherPurchase = anotherCustomersPurchase();
        var otherCartAndIdasSlowView = scenario(idaWithTheSlowViewOn(), otherPurchase.cart());
        var otherCheckedOut = scenario(otherCartAndIdasSlowView, idasCheckout(), otherPurchase.checkOut());

        given(otherCheckedOut)
                .when(attempt(getOrderStatus(otherPurchase.customerId(), otherPurchase.orderId())))
                .then(outcome ->
                        assertThat(outcome.response().status().isError()).isTrue());
    }

    @Test
    public void anotherCustomersOrderIsPlacedOnceIdasHeldWriteIsReleased() {
        var otherPurchase = anotherCustomersPurchase();
        var otherCartAndIdasSlowView = scenario(idaWithTheSlowViewOn(), otherPurchase.cart());
        var otherCheckedOut = scenario(otherCartAndIdasSlowView, idasCheckout(), otherPurchase.checkOut());

        given(otherCheckedOut)
                .when(time.passesUntilNothingIsHeld(timings.slowWrite()))
                .then(outcome ->
                        assertThat(eventsOf(otherPurchase, "OrderPlaced")).hasSize(1));
    }

    @Test
    public void thePageOffersOnlyTheSlowView() {
        given(scenario(workshopRuns, visitor.logsInAs("Ida")))
                .when(visitor.opensTheDeveloperTools())
                .then(expectResponse(
                        OK,
                        htmlContaining("Slow view"),
                        htmlNotContaining("Two consumers per queue", "Switch on: Two consumers per queue")));
    }

    private TestStep[] idaCheckedOutWithTheSlowViewOn() {
        return scenario(idaWithTheSlowViewOn(), idasCheckout());
    }

    private TestStep[] idaWithTheSlowViewOn() {
        var idaLoggedIn = scenario(workshopRuns, visitor.logsInAs("Ida"));
        var idaWithTwoProducts = scenario(
                idaLoggedIn,
                asVisitor(customerId -> addProductItem(customerId, shoes, 1)),
                asVisitor(customerId -> addProductItem(customerId, shirt, 1)));

        return scenario(idaWithTwoProducts, visitor.switchesTheSlowView(true));
    }

    private TestStep idasCheckout() {
        return waitingOnlyFor(
                asVisitor(customerId -> checkOut(customerId, weakETag(1))),
                "shopping-carts-external",
                "orders-shopping_carts-external");
    }

    private static Order.Id orderOf(UUID customerId) {
        return new Purchase(customerId).orderId();
    }

    private TestRequest asVisitor(Function<UUID, TestRequest> request) {
        return client -> request.apply(visitor.customerId()).apply(client);
    }

    private long lastGlobalPosition() {
        return ((Number) stored("select last_value from global_message_position")
                        .getFirst()
                        .get("last_value"))
                .longValue();
    }
}
