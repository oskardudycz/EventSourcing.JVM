package io.eventdriven.ecommerce.shoppingcarts.currentcart;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartEvent.*;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.*;
import static org.springframework.http.HttpStatus.*;

import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.Time;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartEvent;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartFacade;
import io.eventdriven.ecommerce.shoppingcarts.pricing.ChangeablePrices;
import io.eventdriven.ecommerce.shoppingcarts.productitems.PricedProductItem;
import io.eventdriven.ecommerce.shoppingcarts.productitems.ProductItem;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({OutsideWorld.class, RecordedEventsConfiguration.class})
public class CustomerShoppingCartsTests extends ApiE2ESpecification {
    @Autowired
    private ChangeablePrices prices;

    @Autowired
    private Time time;

    private final UUID customerId = UUID.randomUUID();
    private final UUID shoes = UUID.randomUUID();

    @Test
    public void addingAProductWithoutCartsStartsTheFirstCart() {
        given(prices.priceOf(shoes, 10))
                .when(addProductItem(customerId, shoes, 1))
                .then(expectAppended(addedTo(cartOf(customerId, 1), customerId)));
    }

    @Test
    public void theFirstProductMakesItsCartTheCurrentOne() {
        given(cart(cartOf(customerId, 1), addedTo(cartOf(customerId, 1), customerId)))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK, body(Map.of("shoppingCartId", cartOf(customerId, 1).value()))));
    }

    @Test
    public void addingAProductAfterCheckoutStartsTheNextCart() {
        given(
                        prices.priceOf(shoes, 10),
                        cart(
                                cartOf(customerId, 1),
                                addedTo(cartOf(customerId, 1), customerId),
                                checkedOut(cartOf(customerId, 1))))
                .when(addProductItem(customerId, shoes, 1))
                .then(expectAppended(addedTo(cartOf(customerId, 2), customerId)));
    }

    @Test
    public void theNextCartBecomesTheCurrentOne() {
        given(
                        cart(
                                cartOf(customerId, 1),
                                addedTo(cartOf(customerId, 1), customerId),
                                checkedOut(cartOf(customerId, 1))),
                        cart(cartOf(customerId, 2), addedTo(cartOf(customerId, 2), customerId)))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK, body(Map.of("shoppingCartId", cartOf(customerId, 2).value()))));
    }

    @Test
    public void anotherCustomersCartIsNotCounted() {
        var otherCustomerId = UUID.randomUUID();

        given(
                        prices.priceOf(shoes, 10),
                        cart(cartOf(otherCustomerId, 1), addedTo(cartOf(otherCustomerId, 1), otherCustomerId)))
                .when(addProductItem(customerId, shoes, 1))
                .then(expectAppended(addedTo(cartOf(customerId, 1), customerId)));
    }

    private static ShoppingCart.Id cartOf(UUID customerId, int cartNumber) {
        return ShoppingCart.Id.of(customerId, cartNumber);
    }

    private TestStep cart(ShoppingCart.Id shoppingCartId, ShoppingCartEvent... events) {
        return (TestAction) () -> eventStore.append(
                ShoppingCartFacade.mapToStreamId(shoppingCartId), ExpectedStreamVersion.any(), (Object[]) events);
    }

    private ProductItemAddedToShoppingCart addedTo(ShoppingCart.Id shoppingCartId, UUID cartCustomerId) {
        return new ProductItemAddedToShoppingCart(
                shoppingCartId, cartCustomerId, new PricedProductItem(new ProductItem(shoes, 1), 10), time.now());
    }

    private ShoppingCartCheckedOut checkedOut(ShoppingCart.Id shoppingCartId) {
        return new ShoppingCartCheckedOut(shoppingCartId, time.now());
    }

    @Override
    protected boolean isAbout(Object message) {
        return message instanceof ShoppingCartEvent && message.toString().contains(customerId.toString());
    }
}
