package io.eventdriven.ecommerce.orders;

import static io.eventdriven.testing.documentation.ApiDocuments.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

@ActiveProfiles("in-memory")
@SpringBootTest
@AutoConfigureMockMvc
public class OrdersDocumentationTests {
    @Autowired
    private MockMvc mvc;

    @Test
    public void ordersDocumentsItsInternalChannelAndItsOwnQueues() throws Exception {
        assertThat(channelsOf(asyncApi()))
                .isEqualTo(Map.of(
                        "orders-internal",
                                Set.of(
                                        "PlaceOrder",
                                        "RecordOrderPaymentAuthorization",
                                        "RecordOrderStockReservation",
                                        "RecordOrderPackageSent",
                                        "RecordOrderPaymentCapture",
                                        "RecordOrderPaymentFailure",
                                        "RecordOrderShipmentFailure",
                                        "CloseUnpaidOrder"),
                        "orders-shopping_carts-external", Set.of("ShoppingCartCheckedOut"),
                        "orders-payments-responses", Set.of("PaymentAuthorized", "PaymentCaptured", "PaymentFailed"),
                        "orders-shipments-responses", Set.of("StockReserved", "PackageWasSent", "ShipmentFailed"),
                        "payments-requests", Set.of("AuthorizePayment", "CapturePayment", "CancelPayment"),
                        "shipments-requests", Set.of("ReserveStock", "RequestFulfillment", "ReleaseStock")));
    }

    @Test
    public void ordersPaymentsResponsesShowsItsBindingToPaymentsResponses() throws Exception {
        assertThat(channelDescriptionOf(asyncApi(), "orders-payments-responses"))
                .contains("payments-responses")
                .contains("ecommerce.order.*");
    }

    @Test
    public void eachQueueThatReadsAnotherChannelShowsItsBindingAndTheOthersShowNone() throws Exception {
        var document = asyncApi();

        assertThat(channelDescriptionOf(document, "orders-shipments-responses"))
                .isEqualTo("Bound to `shipments-responses` with `ecommerce.order.*`.");
        assertThat(channelDescriptionOf(document, "orders-shopping_carts-external"))
                .isEqualTo("Bound to `shopping_carts-external` with `#`.");
        assertThat(channelDescriptionOf(document, "orders-internal")).isEmpty();
    }

    @Test
    public void theDocumentHasOnlyTheOperationsOfItsModule() throws Exception {
        assertThat(actionsOf(asyncApi()))
                .isEqualTo(Map.of(
                        "orders-internal", Set.of("send", "receive"),
                        "orders-shopping_carts-external", Set.of("receive"),
                        "orders-payments-responses", Set.of("receive"),
                        "orders-shipments-responses", Set.of("receive"),
                        "payments-requests", Set.of("send"),
                        "shipments-requests", Set.of("send")));
    }

    @Test
    public void eachOperationAndMessageHasTheInMemoryBinding() throws Exception {
        var document = asyncApi();

        for (var operation : document.get("operations").values())
            assertThat(operation.get("bindings").propertyNames())
                    .as("operation")
                    .containsExactly("x-in-memory");
        for (var message : document.get("components").get("messages").values())
            assertThat(message.get("bindings").propertyNames()).as("message").containsExactly("x-in-memory");
    }

    @Test
    public void eachOperationIsNamedAfterItsHandler() throws Exception {
        assertThat(operationIdsOf(asyncApi()))
                .contains(
                        "orders-shopping_carts-external_receive_onShoppingCartCheckedOut",
                        "orders-internal_send_onShoppingCartCheckedOut",
                        "payments-requests_send_onOrderPlaced",
                        "shipments-requests_send_onOrderPlaced",
                        "orders-payments-responses_receive_onPaymentAuthorized",
                        "payments-requests_send_onOrderCanceled");
    }

    @Test
    public void eachOperationAndMessageIsDescribed() throws Exception {
        var document = asyncApi();

        for (var operation : document.get("operations").properties())
            assertThat(operation.getValue().get("description").asString())
                    .as(operation.getKey())
                    .isNotBlank()
                    .isNotEqualTo("Auto-generated description");
        for (var message : document.get("components").get("messages").properties())
            assertThat(message.getValue().path("description").asString(""))
                    .as(message.getKey())
                    .isNotBlank();
    }

    @Test
    public void theOrdersHaveTheirOwnOpenApiDocument() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session']")
                        .exists())
                .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current']")
                        .doesNotExist());
    }

    @Test
    public void theOperationsAreNamedAfterTheCommandsAndTheViews() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders'].get.operationId")
                        .value("CustomerOrders"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders/{orderId}'].get.operationId")
                        .value("OrderStatus"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders/{orderId}/cancel'].post.operationId")
                        .value("CancelOrder"))
                .andExpect(
                        jsonPath("$.paths['/customers/{customerId}/orders/{orderId}/retry-payment'].post.operationId")
                                .value("RetryOrderPayment"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session'].post.operationId")
                        .value("CreateCheckoutSession"));
    }

    @Test
    public void cancelingAnOrderIsDocumentedAsAccepted() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders/{orderId}/cancel'].post.responses['202']")
                        .exists())
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders/{orderId}/cancel'].post.responses['200']")
                        .doesNotExist());
    }

    @Test
    public void retryingAPaymentIsDocumentedAsAccepted() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/retry-payment'].post.responses['202']")
                        .exists())
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/retry-payment'].post.responses['200']")
                        .doesNotExist());
    }

    @Test
    public void readsAreQueriesAndChangesAreCommandsForEventCatalog() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders'].get['x-eventcatalog-message-type']")
                        .value("query"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}'].get['x-eventcatalog-message-type']")
                        .value("query"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/cancel'].post['x-eventcatalog-message-type']")
                        .value("command"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/retry-payment'].post['x-eventcatalog-message-type']")
                        .value("command"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session'].post['x-eventcatalog-message-type']")
                        .value("command"));
    }

    @Test
    public void theOperationsAreTaggedWithTheirModule() throws Exception {
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath("$.tags[0].name").value("Orders"))
                .andExpect(
                        jsonPath("$.tags[0].description")
                                .value(
                                        "The customer's orders: their status, canceling, paying again and the checkout page of a payment"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders'].get.tags")
                        .value("Orders"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session'].post.tags")
                        .value("Orders"));
    }

    @Test
    public void readingAnOrderDocumentsItsVersionAndTheWaitForANewerOne() throws Exception {
        var order = "$.paths['/customers/{customerId}/orders/{orderId}'].get.responses";
        mvc.perform(get("/v3/api-docs/orders"))
                .andExpect(jsonPath(order + "['200'].headers.ETag").exists())
                .andExpect(jsonPath(order + "['200'].content").exists())
                .andExpect(jsonPath(order + "['304']").exists())
                .andExpect(jsonPath(order + "['404']").exists())
                .andExpect(jsonPath(order + "['503'].headers.Retry-After").exists());
    }

    @Test
    public void aMissingOrUnavailableOrderStatusIsDocumentedAsProblemDetails() throws Exception {
        var responses = "$.paths['/customers/{customerId}/orders/{orderId}'].get.responses";
        var problemDetails = ".content['application/problem+json'].schema['$ref']";
        var document = mvc.perform(get("/v3/api-docs/orders"));

        for (var property : List.of("type", "title", "status", "detail", "instance"))
            document.andExpect(jsonPath("$.components.schemas.ProblemDetail.properties." + property)
                    .exists());
        for (var status : List.of("404", "503"))
            document.andExpect(jsonPath(responses + "['" + status + "']" + problemDetails)
                    .value("#/components/schemas/ProblemDetail"));
        for (var status : List.of("404", "503"))
            document.andExpect(
                    jsonPath(responses + "['" + status + "'].content['*/*']").doesNotExist());
        document.andExpect(jsonPath(responses + "['503'].headers.Retry-After").exists());
    }

    private JsonNode asyncApi() throws Exception {
        return asyncApiOf(mvc, "orders");
    }
}
