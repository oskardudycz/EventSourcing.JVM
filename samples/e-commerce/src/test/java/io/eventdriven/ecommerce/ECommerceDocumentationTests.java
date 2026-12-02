package io.eventdriven.ecommerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageMetadata;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("in-memory")
@SpringBootTest
@AutoConfigureMockMvc
public class ECommerceDocumentationTests {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private MessageBus messageBus;

    @Nested
    public class AnsweringFromTheDocsOnly {
        private static final Path catalog = Path.of("eventcatalog");

        @Test
        public void eachToolsQuestionIsAnsweredByTheDocs() throws Exception {
            var ordersService = Files.readString(catalog.resolve("domains/orders/services/orders-service/index.mdx"));
            assertThat(ordersService.substring(ordersService.indexOf("receives:")))
                    .as("the orders module receives PaymentFailed")
                    .contains("io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentFailed");

            var ordersAsyncApi = JsonMapper.builder()
                    .build()
                    .readTree(mvc.perform(get("/springwolf/docs/orders"))
                            .andReturn()
                            .getResponse()
                            .getContentAsString());
            assertThat(ordersAsyncApi.get("channels").values().stream()
                            .filter(channel -> channel.get("address").asString().equals("orders-payments-responses"))
                            .map(channel -> channel.path("description").asString("")))
                    .containsExactly("Bound to `payments-responses` with `ecommerce.order.*`.");

            assertThat(Files.readString(catalog.resolve("domains/shipments/services/shipments-service/index.mdx")))
                    .as("the shipments team owns the shipments service")
                    .containsPattern("owners:\\s+- shipments");

            assertThat(Files.readString(catalog.resolve("domains/payments/ubiquitous-language.mdx")))
                    .contains("name: Capture");

            mvc.perform(get("/v3/api-docs/orders"))
                    .andExpect(
                            jsonPath("$.paths['/customers/{customerId}/orders/{orderId}/cancel'].post.responses['202']")
                                    .exists());
        }
    }

    @Nested
    public class OpenApiDocuments {
        @Test
        public void theOpenApiDocumentDescribesTheCustomersEndpointsOnly() throws Exception {
            mvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post")
                            .exists())
                    .andExpect(jsonPath(
                                    "$.paths['/customers/{customerId}/orders/{orderId}/payments/{paymentId}/checkout-session'].post")
                            .exists())
                    .andExpect(
                            jsonPath("$.paths['/sandbox/checkout/{sessionId}']").doesNotExist())
                    .andExpect(jsonPath("$.paths['/shop']").doesNotExist());
        }
    }

    @Nested
    public class PublishingFromSpringwolf {
        @Test
        public void theUiCanPublishOnTheInMemoryBus() throws Exception {
            mvc.perform(get("/springwolf/plugin/x-in-memory/publish")).andExpect(status().isOk());
        }

        @Test
        public void aMessagePublishedFromTheUiReachesTheBus() throws Exception {
            var shipmentId = Shipment.Id.of(UUID.randomUUID());
            var published = new ArrayList<Object>();
            messageBus.use(envelope -> published.add(envelope.message()));

            mvc.perform(post("/springwolf/plugin/x-in-memory/publish")
                            .param("topic", "shipments-internal")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
              {
                "type": "io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent",
                "payload": "{\\"shipmentId\\": \\"%s\\", \\"carrier\\": \\"DHL\\", \\"trackingNumber\\": \\"123\\"}"
              }
              """.formatted(shipmentId)))
                    .andExpect(status().isOk());

            assertThat(published).contains(new ConfirmPackageSent(shipmentId, "DHL", "123"));
        }

        @Test
        public void aMessagePublishedFromTheUiKeepsTheIdsGivenInItsHeaders() throws Exception {
            var shipmentId = Shipment.Id.of(UUID.randomUUID());
            var correlationId = UUID.randomUUID().toString();
            var causationId = UUID.randomUUID().toString();
            var customerId = UUID.randomUUID().toString();
            var metadata = new ArrayList<MessageMetadata>();
            messageBus.use(envelope -> {
                if (envelope.message() instanceof ConfirmPackageSent sent
                        && sent.shipmentId().equals(shipmentId)) metadata.add(envelope.metadata());
            });

            mvc.perform(post("/springwolf/plugin/x-in-memory/publish")
                            .param("topic", "shipments-internal")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
              {
                "type": "io.eventdriven.ecommerce.shipments.ShipmentCommand.ConfirmPackageSent",
                "payload": "{\\"shipmentId\\": \\"%s\\", \\"carrier\\": \\"DHL\\", \\"trackingNumber\\": \\"123\\"}",
                "headers": {"correlationId": "%s", "causationId": "%s", "customerId": "%s"}
              }
              """.formatted(shipmentId, correlationId, causationId, customerId)))
                    .andExpect(status().isOk());

            assertThat(metadata).singleElement().satisfies(published -> {
                assertThat(published.correlationId()).isEqualTo(correlationId);
                assertThat(published.causationId()).isEqualTo(causationId);
                assertThat(published.customerId()).isEqualTo(customerId);
            });
        }

        @Test
        public void aMessageTheBusCannotRouteIsRefusedSayingWhy() throws Exception {
            mvc.perform(post("/springwolf/plugin/x-in-memory/publish")
                            .param("topic", "shopping_carts-external")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
              {
                "type": "io.eventdriven.ecommerce.shoppingcarts.external.ShoppingCartExternalEvent.ShoppingCartCheckedOut",
                "payload": "{\\"shoppingCartId\\": \\"urn:ecommerce:cart:%s-1\\"}"
              }
              """.formatted(UUID.randomUUID())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail", containsString("ShoppingCartCheckedOut")))
                    .andExpect(jsonPath("$.detail", containsString("cartId")));
        }
    }
}
