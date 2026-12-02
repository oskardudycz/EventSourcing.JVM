package io.eventdriven.ecommerce.orders;

import static io.eventdriven.ecommerce.orders.OrderCommand.CancelOrder;
import static io.eventdriven.ecommerce.orders.OrderCommand.RetryOrderPayment;

import io.eventdriven.core.http.ConditionalRead;
import io.eventdriven.core.identifiers.Urns;
import io.eventdriven.core.projections.LongPolling;
import io.eventdriven.core.projections.ViewNotCaughtUpException;
import io.eventdriven.ecommerce.orders.getcustomerorders.CustomerOrder;
import io.eventdriven.ecommerce.orders.getcustomerorders.CustomerOrders;
import io.eventdriven.ecommerce.orders.getorderstatus.OrderStatus;
import io.eventdriven.ecommerce.orders.getorderstatus.OrderStatuses;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentFacade;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/customers/{customerId}/orders")
@Tag(
        name = "Orders",
        description = "The customer's orders: their status, canceling, paying again and the checkout page of a payment")
public class OrdersController {
    private final OrderFacade orders;
    private final PaymentFacade payments;
    private final CustomerOrders customerOrders;
    private final OrderStatuses orderStatuses;
    private final Duration longPollingDeadline;

    public OrdersController(
            OrderFacade orders,
            PaymentFacade payments,
            CustomerOrders customerOrders,
            OrderStatuses orderStatuses,
            @Value("${api.long-polling.deadline}") Duration longPollingDeadline) {
        this.longPollingDeadline = longPollingDeadline;
        this.orders = orders;
        this.payments = payments;
        this.customerOrders = customerOrders;
        this.orderStatuses = orderStatuses;
    }

    @GetMapping
    @Operation(operationId = "CustomerOrders")
    public List<CustomerOrder> list(@PathVariable UUID customerId) {
        return customerOrders.of(customerId);
    }

    @GetMapping("/{orderId}")
    @Operation(
            operationId = "OrderStatus",
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "The order's status.",
                        headers =
                                @Header(name = HttpHeaders.ETAG, description = "The order's version, such as W/\"2\"")),
                @ApiResponse(
                        responseCode = "304",
                        description = "No version newer than the one in If-None-Match arrived within a second."),
                @ApiResponse(
                        responseCode = "404",
                        description =
                                "The customer has no such order yet. Right after a checkout, the order may still be on its way: ask again for a few seconds.",
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class))),
                @ApiResponse(
                        responseCode = "503",
                        description =
                                "The order is stored, but its status isn't there yet after waiting a second. Ask again after Retry-After.",
                        headers =
                                @Header(
                                        name = HttpHeaders.RETRY_AFTER,
                                        description = "Seconds to wait before asking again"),
                        content =
                                @Content(
                                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                                        schema = @Schema(implementation = ProblemDetail.class)))
            })
    public ResponseEntity<OrderStatus> status(
            @PathVariable UUID customerId,
            @PathVariable String orderId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) @Nullable String ifNoneMatch) {
        return ConditionalRead.newerThan(
                ifNoneMatch,
                () -> findStatus(customerId, orderId),
                () -> notFoundOrNotCaughtUp(customerId, orderId),
                longPollingDeadline);
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(
            operationId = "CancelOrder",
            responses =
                    @ApiResponse(
                            responseCode = "202",
                            description =
                                    "Accepted. The order decides whether it can still be canceled, and the order page shows the result."))
    public ResponseEntity<Void> cancel(@PathVariable UUID customerId, @PathVariable String orderId) {
        orders.cancelOrder(
                new CancelOrder(statusOf(customerId, orderId).getOrderId(), Order.CancellationReason.Requested));

        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{orderId}/retry-payment")
    @Operation(
            operationId = "RetryOrderPayment",
            responses =
                    @ApiResponse(
                            responseCode = "202",
                            description =
                                    "Accepted. The order decides whether it can start a new payment, and the order page shows the result."))
    public ResponseEntity<Void> retryPayment(@PathVariable UUID customerId, @PathVariable String orderId) {
        orders.retryOrderPayment(
                new RetryOrderPayment(statusOf(customerId, orderId).getOrderId()));

        return ResponseEntity.accepted().build();
    }

    @PostMapping("/{orderId}/payments/{paymentId}/checkout-session")
    @Operation(operationId = "CreateCheckoutSession")
    public ResponseEntity<Void> openCheckout(
            @PathVariable UUID customerId, @PathVariable String orderId, @PathVariable String paymentId) {
        var order = statusOf(customerId, orderId);
        var orderStatusPage = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/shop/customers/{customerId}/orders/{orderId}")
                .buildAndExpand(customerId, orderId)
                .toUri();

        var session = payments.createCheckoutSession(new PaymentFacade.CreateCheckoutSession(
                new Payment.Id(Urns.of("ecommerce", "payment", paymentId)),
                order.getOrderId().value(),
                orderStatusPage,
                orderStatusPage));

        return ResponseEntity.status(HttpStatus.SEE_OTHER)
                .location(session.url())
                .build();
    }

    private OrderStatus statusOf(UUID customerId, String orderId) {
        return LongPolling.retryIfNotFound(() -> findStatus(customerId, orderId), longPollingDeadline)
                .orElseThrow(() -> notFoundOrNotCaughtUp(customerId, orderId));
    }

    private Optional<OrderStatus> findStatus(UUID customerId, String orderId) {
        return orderStatuses
                .get(idOf(orderId))
                .filter(status -> status.getCustomerId().equals(customerId));
    }

    private RuntimeException notFoundOrNotCaughtUp(UUID customerId, String orderId) {
        if (orderStatuses.get(idOf(orderId)).isEmpty() && orders.isPlaced(idOf(orderId)))
            return new ViewNotCaughtUpException("Order '%s' is still being processed".formatted(orderId));

        return new NoSuchElementException("Order '%s' was not found".formatted(orderId));
    }

    private static Order.Id idOf(String orderId) {
        return new Order.Id(Urns.of("ecommerce", "order", orderId));
    }
}
