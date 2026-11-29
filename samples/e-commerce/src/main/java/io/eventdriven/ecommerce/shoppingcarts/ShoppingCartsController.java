package io.eventdriven.ecommerce.shoppingcarts;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartCommand.*;

import io.eventdriven.core.http.ConditionalRead;
import io.eventdriven.core.projections.LongPolling;
import io.eventdriven.ecommerce.shoppingcarts.currentcart.CustomerShoppingCarts;
import io.eventdriven.ecommerce.shoppingcarts.getcart.Cart;
import io.eventdriven.ecommerce.shoppingcarts.getcart.Carts;
import io.eventdriven.ecommerce.shoppingcarts.productitems.ProductItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ETag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/customers/{customerId}/shopping-carts/current")
@Tag(name = "Shopping carts", description = "The customer's current shopping cart and its checkout")
public class ShoppingCartsController {
    public record AddProductItemRequest(UUID productId, int quantity) {}

    private final ShoppingCartFacade shoppingCarts;
    private final CustomerShoppingCarts customerShoppingCarts;
    private final Carts carts;
    private final Duration longPollingDeadline;

    public ShoppingCartsController(
            ShoppingCartFacade shoppingCarts,
            CustomerShoppingCarts customerShoppingCarts,
            Carts carts,
            @Value("${api.long-polling.deadline}") Duration longPollingDeadline) {
        this.longPollingDeadline = longPollingDeadline;
        this.shoppingCarts = shoppingCarts;
        this.customerShoppingCarts = customerShoppingCarts;
        this.carts = carts;
    }

    @GetMapping
    @Operation(operationId = "Cart")
    public ResponseEntity<Cart> get(
            @PathVariable UUID customerId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) @Nullable String ifNoneMatch) {
        return ConditionalRead.newerThan(
                ifNoneMatch,
                () -> customerShoppingCarts.currentOf(customerId).flatMap(carts::get),
                () -> noOpenCart(customerId),
                longPollingDeadline);
    }

    @PostMapping("/product-items")
    @Operation(operationId = "AddProductItemToShoppingCart")
    public ResponseEntity<Void> addProductItem(
            @PathVariable UUID customerId, @RequestBody AddProductItemRequest request) {
        var version =
                shoppingCarts.addProductItem(customerId, new ProductItem(request.productId(), request.quantity()));

        return ResponseEntity.ok().eTag(eTagOf(version)).build();
    }

    @DeleteMapping("/product-items")
    @Operation(operationId = "RemoveProductItemFromShoppingCart")
    public ResponseEntity<Void> removeProductItem(
            @PathVariable UUID customerId,
            @RequestParam UUID productId,
            @RequestParam int quantity,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch) {
        var version = shoppingCarts.removeProductItem(new RemoveProductItemFromShoppingCart(
                currentCartOf(customerId), new ProductItem(productId, quantity), versionOf(ifMatch)));

        return ResponseEntity.ok().eTag(eTagOf(version)).build();
    }

    @PostMapping("/checkout")
    @Operation(
            operationId = "CheckOutShoppingCart",
            responses =
                    @ApiResponse(
                            responseCode = "202",
                            description =
                                    "Accepted. The orders module places the order, and the Location header points to its status."))
    public ResponseEntity<?> checkOut(
            @PathVariable UUID customerId, @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch) {
        var cartId = currentCartOf(customerId);
        var version = shoppingCarts.checkOut(new CheckOutShoppingCart(cartId, versionOf(ifMatch)));

        if (!shoppingCarts.isCheckedOut(cartId))
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .eTag(eTagOf(version))
                    .body(ProblemDetail.forStatusAndDetail(
                            HttpStatus.CONFLICT, "Prices changed. Read the cart and check out again."));

        return ResponseEntity.accepted()
                .location(URI.create("/customers/%s/orders/%s".formatted(customerId, cartId.tail())))
                .build();
    }

    private static String eTagOf(long version) {
        return new ETag(String.valueOf(version), true).formattedTag();
    }

    private static long versionOf(String ifMatch) {
        var eTags = ETag.parse(ifMatch);

        if (eTags.isEmpty()) throw new IllegalArgumentException("If-Match has no ETag");

        return Long.parseLong(eTags.getFirst().tag());
    }

    private ShoppingCart.Id currentCartOf(UUID customerId) {
        return LongPolling.retryIfNotFound(() -> customerShoppingCarts.currentOf(customerId), longPollingDeadline)
                .orElseThrow(() -> noOpenCart(customerId));
    }

    private static NoSuchElementException noOpenCart(UUID customerId) {
        return new NoSuchElementException("Customer '%s' has no open cart".formatted(customerId));
    }
}
