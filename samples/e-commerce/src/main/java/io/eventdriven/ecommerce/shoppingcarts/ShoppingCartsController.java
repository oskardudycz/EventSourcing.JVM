package io.eventdriven.ecommerce.shoppingcarts;

import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartCommand.*;

import io.eventdriven.core.http.ConditionalRead;
import io.eventdriven.core.http.PreconditionRequiredException;
import io.eventdriven.core.projections.LongPolling;
import io.eventdriven.ecommerce.shoppingcarts.currentcart.CustomerShoppingCarts;
import io.eventdriven.ecommerce.shoppingcarts.getcart.Cart;
import io.eventdriven.ecommerce.shoppingcarts.getcart.Carts;
import io.eventdriven.ecommerce.shoppingcarts.productitems.ProductItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ETag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/customers/{customerId}/shopping-carts/current")
@Tag(name = "Shopping carts", description = "The customer's current shopping cart and its checkout")
public class ShoppingCartsController {
    public record AddProductItemRequest(UUID productId, int quantity) {}

    private static final String IF_MATCH_NEEDS_THE_VERSION =
            "If-Match must hold the version of the cart you read, such as W/\"2\", from the cart's ETag.";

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
    @Operation(
            operationId = "Cart",
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "The cart.",
                        headers =
                                @Header(name = HttpHeaders.ETAG, description = "The cart's version, such as W/\"2\"")),
                @ApiResponse(
                        responseCode = "304",
                        description = "No version newer than the one in If-None-Match arrived within a second."),
                @ApiResponse(
                        responseCode = "404",
                        description =
                                "The customer has no open cart yet. Right after the first product is added, the cart may still be on its way: ask again for a few seconds.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class)))
            })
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
    @Operation(
            operationId = "AddProductItemToShoppingCart",
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "Added.",
                        headers =
                                @Header(name = HttpHeaders.ETAG, description = "The cart's version, such as W/\"2\"")),
                @ApiResponse(
                        responseCode = "400",
                        description = "The product or the quantity is invalid.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class)))
            })
    public ResponseEntity<Void> addProductItem(
            @PathVariable UUID customerId, @RequestBody AddProductItemRequest request) {
        var version =
                shoppingCarts.addProductItem(customerId, new ProductItem(request.productId(), request.quantity()));

        return ResponseEntity.ok().eTag(eTagOf(version)).build();
    }

    @DeleteMapping("/product-items")
    @Operation(
            operationId = "RemoveProductItemFromShoppingCart",
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "Removed.",
                        headers =
                                @Header(name = HttpHeaders.ETAG, description = "The cart's version, such as W/\"2\"")),
                @ApiResponse(
                        responseCode = "400",
                        description = "If-Match holds no version.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "404",
                        description =
                                "The customer has no open cart yet. Right after the first product is added, the cart may still be on its way: ask again for a few seconds.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "409",
                        description = "The cart doesn't hold that much of the product.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "412",
                        description = "The cart has changed since the version in If-Match. Read it again.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "428",
                        description = "If-Match is missing or is *.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class)))
            })
    public ResponseEntity<Void> removeProductItem(
            @PathVariable UUID customerId,
            @RequestParam UUID productId,
            @RequestParam int quantity,
            @Parameter(required = true, description = "The version of the cart you read, such as W/\"2\"")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable String ifMatch) {
        var version = shoppingCarts.removeProductItem(new RemoveProductItemFromShoppingCart(
                currentCartOf(customerId), new ProductItem(productId, quantity), versionOf(ifMatch)));

        return ResponseEntity.ok().eTag(eTagOf(version)).build();
    }

    @PostMapping("/checkout")
    @Operation(
            operationId = "CheckOutShoppingCart",
            responses = {
                @ApiResponse(
                        responseCode = "202",
                        description =
                                "Accepted. The orders module places the order, and the Location header points to its status.",
                        headers = @Header(name = HttpHeaders.LOCATION, description = "The order's status")),
                @ApiResponse(
                        responseCode = "400",
                        description = "If-Match holds no version.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "404",
                        description =
                                "The customer has no open cart yet. Right after the first product is added, the cart may still be on its way: ask again for a few seconds.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "409",
                        description = "Prices changed. Read the cart and check out again with its new version.",
                        headers = @Header(name = HttpHeaders.ETAG, description = "The cart's version, such as W/\"2\""),
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "412",
                        description = "The cart has changed since the version in If-Match. Read it again.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "428",
                        description = "If-Match is missing or is *.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class)))
            })
    public ResponseEntity<?> checkOut(
            @PathVariable UUID customerId,
            @Parameter(required = true, description = "The version of the cart you read, such as W/\"2\"")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable String ifMatch) {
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

    private static long versionOf(@Nullable String ifMatch) {
        var eTags = ifMatch != null ? ETag.parse(ifMatch) : List.<ETag>of();

        if (ifMatch == null || eTags.stream().anyMatch(ETag::isWildcard))
            throw new PreconditionRequiredException(IF_MATCH_NEEDS_THE_VERSION);
        if (eTags.isEmpty()) throw new IllegalArgumentException(IF_MATCH_NEEDS_THE_VERSION);

        try {
            return Long.parseLong(eTags.getFirst().tag());
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(IF_MATCH_NEEDS_THE_VERSION);
        }
    }

    private ShoppingCart.Id currentCartOf(UUID customerId) {
        return LongPolling.retryIfNotFound(() -> customerShoppingCarts.currentOf(customerId), longPollingDeadline)
                .orElseThrow(() -> noOpenCart(customerId));
    }

    private static NoSuchElementException noOpenCart(UUID customerId) {
        return new NoSuchElementException("Customer '%s' has no open cart".formatted(customerId));
    }
}
