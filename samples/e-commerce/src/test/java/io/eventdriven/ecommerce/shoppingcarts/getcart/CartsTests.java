package io.eventdriven.ecommerce.shoppingcarts.getcart;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartEvent.*;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.getCart;
import static org.springframework.http.HttpStatus.*;

import io.eventdriven.core.eventstore.ExpectedStreamVersion;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.Time;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartEvent;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartFacade;
import io.eventdriven.ecommerce.shoppingcarts.productitems.PricedProductItem;
import io.eventdriven.ecommerce.shoppingcarts.productitems.ProductItem;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({OutsideWorld.class, RecordedEventsConfiguration.class})
public class CartsTests extends ApiE2ESpecification {
    @Autowired
    private Time time;

    private final UUID customerId = UUID.randomUUID();
    private final ShoppingCart.Id cartId = ShoppingCart.Id.of(customerId, 1);
    private final UUID shoes = UUID.randomUUID();
    private final UUID shirt = UUID.randomUUID();

    @Test
    public void theFirstProductStartsTheCartWithItsPriceAndTotal() {
        given(cart(added(shoes, 2, 50)))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK,
                        headers(Map.of(HttpHeaders.ETAG, weakETag(0))),
                        body(Map.of(
                                "shoppingCartId",
                                cartId.value(),
                                "customerId",
                                customerId.toString(),
                                "lines",
                                List.of(Map.of("productId", shoes.toString(), "quantity", 2, "unitPrice", 50.0)),
                                "totalPrice",
                                100.0,
                                "checkedOut",
                                false))));
    }

    @Test
    public void addingTheSameProductAgainAddsToItsLine() {
        given(cart(added(shoes, 2, 50), added(shirt, 1, 30), added(shoes, 1, 50)))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK,
                        headers(Map.of(HttpHeaders.ETAG, weakETag(2))),
                        body(Map.of(
                                "lines",
                                List.of(
                                        Map.of("productId", shoes.toString(), "quantity", 3, "unitPrice", 50.0),
                                        Map.of("productId", shirt.toString(), "quantity", 1, "unitPrice", 30.0)),
                                "totalPrice",
                                180.0))));
    }

    @Test
    public void removingPartOfAProductLowersItsQuantity() {
        given(cart(added(shoes, 2, 50), removed(shoes, 1, 50)))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK,
                        body(Map.of(
                                "lines",
                                List.of(Map.of("productId", shoes.toString(), "quantity", 1, "unitPrice", 50.0))))));
    }

    @Test
    public void removingTheRestOfAProductDropsItsLine() {
        given(cart(added(shoes, 2, 50), removed(shoes, 1, 50), removed(shoes, 1, 50)))
                .when(getCart(customerId))
                .then(expectResponse(OK, body(Map.of("lines", List.of(), "totalPrice", 0.0))));
    }

    @Test
    public void aChangedPriceShowsTheNewPriceAndTotal() {
        given(cart(added(shoes, 2, 50), new ProductItemPriceChanged(cartId, shoes, 50, 60, time.now())))
                .when(getCart(customerId))
                .then(expectResponse(
                        OK,
                        body(Map.of(
                                "lines",
                                List.of(Map.of("productId", shoes.toString(), "quantity", 2, "unitPrice", 60.0)),
                                "totalPrice",
                                120.0))));
    }

    @Test
    public void aCheckedOutCartIsNoLongerShown() {
        given(cart(added(shoes, 2, 50), new ShoppingCartCheckedOut(cartId, time.now())))
                .when(getCart(customerId))
                .then(expectError(NOT_FOUND));
    }

    private TestStep cart(ShoppingCartEvent... events) {
        return (TestAction) () -> eventStore.append(
                ShoppingCartFacade.mapToStreamId(cartId), ExpectedStreamVersion.any(), (Object[]) events);
    }

    private ProductItemAddedToShoppingCart added(UUID productId, int quantity, double unitPrice) {
        return new ProductItemAddedToShoppingCart(
                cartId, customerId, new PricedProductItem(new ProductItem(productId, quantity), unitPrice), time.now());
    }

    private ProductItemRemovedFromShoppingCart removed(UUID productId, int quantity, double unitPrice) {
        return new ProductItemRemovedFromShoppingCart(
                cartId, new PricedProductItem(new ProductItem(productId, quantity), unitPrice), time.now());
    }
}
