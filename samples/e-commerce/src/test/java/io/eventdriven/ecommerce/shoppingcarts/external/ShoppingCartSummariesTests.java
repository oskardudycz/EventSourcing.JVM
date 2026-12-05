package io.eventdriven.ecommerce.shoppingcarts.external;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartEvent.*;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({OutsideWorld.class, RecordedEventsConfiguration.class})
public class ShoppingCartSummariesTests extends ApiE2ESpecification {
    private static final double unitPrice = 12.5;

    @Autowired
    private Time time;

    private final UUID customerId = UUID.randomUUID();
    private final ShoppingCart.Id cartId = ShoppingCart.Id.of(customerId, 1);
    private final ProductItem shoes = new ProductItem(UUID.randomUUID(), 2);
    private final ProductItem shirt = new ProductItem(UUID.randomUUID(), 3);
    private final PricedProductItem pricedShoes = new PricedProductItem(shoes, unitPrice);
    private final PricedProductItem pricedShirt = new PricedProductItem(shirt, unitPrice);

    @Test
    public void checkingOutTheFirstProductPublishesTheCustomersSummary() {
        given(cart(added(pricedShoes)))
                .when(cart(checkedOut()))
                .then(expectPublished(summary(new PricedProductItem[] {pricedShoes}, 25)));
    }

    @Test
    public void checkingOutTwoProductsSumsTheirPrices() {
        given(cart(added(pricedShoes), added(pricedShirt)))
                .when(cart(checkedOut()))
                .then(expectPublished(summary(new PricedProductItem[] {pricedShoes, pricedShirt}, 62.5)));
    }

    @Test
    public void checkingOutTheSameProductAddedTwiceMergesItsQuantities() {
        given(cart(added(pricedShoes), added(pricedShoes)))
                .when(cart(checkedOut()))
                .then(expectPublished(summary(
                        new PricedProductItem[] {new PricedProductItem(new ProductItem(shoes.productId(), 4), unitPrice)
                        },
                        50)));
    }

    @Test
    public void checkingOutAfterARemovedProductSubtractsItsPrice() {
        given(cart(
                        added(pricedShoes),
                        added(pricedShirt),
                        new ProductItemRemovedFromShoppingCart(cartId, pricedShoes, time.now())))
                .when(cart(checkedOut()))
                .then(expectPublished(summary(new PricedProductItem[] {pricedShirt}, 37.5)));
    }

    @Test
    public void checkingOutAfterAPriceChangeUsesTheNewPriceInTheTotal() {
        given(cart(
                        added(pricedShoes),
                        added(pricedShirt),
                        new ProductItemPriceChanged(cartId, shoes.productId(), unitPrice, 15, time.now())))
                .when(cart(checkedOut()))
                .then(expectPublished(
                        summary(new PricedProductItem[] {new PricedProductItem(shoes, 15), pricedShirt}, 67.5)));
    }

    private TestStep cart(ShoppingCartEvent... events) {
        return (TestAction) () -> eventStore.append(
                ShoppingCartFacade.mapToStreamId(cartId), ExpectedStreamVersion.any(), (Object[]) events);
    }

    private ProductItemAddedToShoppingCart added(PricedProductItem productItem) {
        return new ProductItemAddedToShoppingCart(cartId, customerId, productItem, time.now());
    }

    private ShoppingCartCheckedOut checkedOut() {
        return new ShoppingCartCheckedOut(cartId, time.now());
    }

    private ShoppingCartExternalEvent.ShoppingCartCheckedOut summary(
            PricedProductItem[] productItems, double totalPrice) {
        return new ShoppingCartExternalEvent.ShoppingCartCheckedOut(
                cartId, customerId, productItems, totalPrice, time.now());
    }

    @Override
    protected boolean isAbout(Object message) {
        return (message instanceof ShoppingCartExternalEvent || message instanceof ShoppingCartEvent)
                && message.toString().contains(customerId.toString());
    }
}
