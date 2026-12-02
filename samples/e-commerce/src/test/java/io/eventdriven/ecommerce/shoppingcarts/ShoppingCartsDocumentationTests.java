package io.eventdriven.ecommerce.shoppingcarts;

import static io.eventdriven.testing.documentation.ApiDocuments.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

@ActiveProfiles("in-memory")
@SpringBootTest
@AutoConfigureMockMvc
public class ShoppingCartsDocumentationTests {
    @Autowired
    private MockMvc mvc;

    @Test
    public void shoppingCartsDocumentsItsExternalEvents() throws Exception {
        assertThat(channelsOf(asyncApi()))
                .isEqualTo(Map.of("shopping_carts-external", Set.of("ShoppingCartCheckedOut")));
    }

    @Test
    public void theDocumentHasOnlyTheOperationsOfItsModule() throws Exception {
        assertThat(actionsOf(asyncApi())).isEqualTo(Map.of("shopping_carts-external", Set.of("send")));
    }

    @Test
    public void eventsAreMarkedForEventCatalog() throws Exception {
        assertThat(typeOf(asyncApi().get("components").get("messages"), "ShoppingCartCheckedOut"))
                .isEqualTo("event");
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
    public void theShoppingCartsHaveTheirOwnOpenApiDocument() throws Exception {
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current/checkout']")
                        .exists())
                .andExpect(jsonPath("$.paths['/customers/{customerId}/orders']").doesNotExist());
    }

    @Test
    public void theOperationsAreNamedAfterTheCommandsAndTheViews() throws Exception {
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current'].get.operationId")
                        .value("Cart"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].post.operationId")
                        .value("AddProductItemToShoppingCart"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].delete.operationId")
                        .value("RemoveProductItemFromShoppingCart"))
                .andExpect(
                        jsonPath("$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.operationId")
                                .value("CheckOutShoppingCart"));
    }

    @Test
    public void checkingOutACartIsDocumentedAsAccepted() throws Exception {
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.responses['202']")
                        .exists())
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.responses['200']")
                        .doesNotExist());
    }

    @Test
    public void readsAreQueriesAndChangesAreCommandsForEventCatalog() throws Exception {
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current'].get['x-eventcatalog-message-type']")
                        .value("query"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].post['x-eventcatalog-message-type']")
                        .value("command"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].delete['x-eventcatalog-message-type']")
                        .value("command"))
                .andExpect(jsonPath(
                                "$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post['x-eventcatalog-message-type']")
                        .value("command"));
    }

    @Test
    public void theOperationsAreTaggedWithTheirModule() throws Exception {
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(jsonPath("$.tags[0].name").value("Shopping carts"))
                .andExpect(jsonPath("$.tags[0].description")
                        .value("The customer's current shopping cart and its checkout"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current'].get.tags")
                        .value("Shopping carts"))
                .andExpect(jsonPath("$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.tags")
                        .value("Shopping carts"));
    }

    @Test
    public void readingTheCartDocumentsItsVersionAndTheWaitForANewerOne() throws Exception {
        var cart = "$.paths['/customers/{customerId}/shopping-carts/current'].get.responses";
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(jsonPath(cart + "['200'].headers.ETag").exists())
                .andExpect(jsonPath(cart + "['200'].content").exists())
                .andExpect(jsonPath(cart + "['304']").exists());
    }

    @Test
    public void changingACartDocumentsTheNewVersionAndTheAnswersToAMissingOrOldOne() throws Exception {
        var items = "$.paths['/customers/{customerId}/shopping-carts/current/product-items']";
        var checkout = "$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.responses";
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(
                        jsonPath(items + ".post.responses['200'].headers.ETag").exists())
                .andExpect(jsonPath(items + ".delete.responses['200'].headers.ETag")
                        .exists())
                .andExpect(jsonPath(items + ".delete.responses['412']").exists())
                .andExpect(jsonPath(items + ".delete.responses['428']").exists())
                .andExpect(jsonPath(checkout + "['202'].headers.Location").exists())
                .andExpect(jsonPath(checkout + "['409'].headers.ETag").exists())
                .andExpect(jsonPath(checkout + "['412']").exists())
                .andExpect(jsonPath(checkout + "['428']").exists())
                .andExpect(jsonPath("$.paths..parameters[?(@.name == 'If-Match')].required")
                        .value(everyItem(is(true))));
    }

    @Test
    public void errorsOfRemovingAProductItemAreDocumentedAsProblemDetails() throws Exception {
        var responses = "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].delete.responses";
        var problemDetails = ".content['application/problem+json'].schema['$ref']";
        var document = mvc.perform(get("/v3/api-docs/shopping_carts"));

        for (var property : List.of("type", "title", "status", "detail", "instance"))
            document.andExpect(jsonPath("$.components.schemas.ProblemDetail.properties." + property)
                    .exists());
        for (var status : List.of("400", "404", "409", "412", "428"))
            document.andExpect(jsonPath(responses + "['" + status + "']" + problemDetails)
                    .value("#/components/schemas/ProblemDetail"));
    }

    @Test
    public void errorsOfCheckingOutAreDocumentedAsProblemDetailsAndTheConflictKeepsItsETag() throws Exception {
        var responses = "$.paths['/customers/{customerId}/shopping-carts/current/checkout'].post.responses";
        var problemDetails = ".content['application/problem+json'].schema['$ref']";
        var document = mvc.perform(get("/v3/api-docs/shopping_carts"));

        for (var property : List.of("type", "title", "status", "detail", "instance"))
            document.andExpect(jsonPath("$.components.schemas.ProblemDetail.properties." + property)
                    .exists());
        for (var status : List.of("400", "404", "409", "412", "428"))
            document.andExpect(jsonPath(responses + "['" + status + "']" + problemDetails)
                    .value("#/components/schemas/ProblemDetail"));
        document.andExpect(jsonPath(responses + "['409'].headers.ETag").exists());
    }

    @Test
    public void anInvalidProductItemIsDocumentedAsProblemDetails() throws Exception {
        var invalid = "$.paths['/customers/{customerId}/shopping-carts/current/product-items'].post.responses['400']";
        var document = mvc.perform(get("/v3/api-docs/shopping_carts"));

        for (var property : List.of("type", "title", "status", "detail", "instance"))
            document.andExpect(jsonPath("$.components.schemas.ProblemDetail.properties." + property)
                    .exists());
        document.andExpect(jsonPath(invalid + ".content['application/problem+json'].schema['$ref']")
                .value("#/components/schemas/ProblemDetail"));
    }

    @Test
    public void aMissingCartIsDocumentedAsProblemDetails() throws Exception {
        var notFound = "$.paths['/customers/{customerId}/shopping-carts/current'].get.responses['404']";
        var document = mvc.perform(get("/v3/api-docs/shopping_carts"));

        for (var property : List.of("type", "title", "status", "detail", "instance"))
            document.andExpect(jsonPath("$.components.schemas.ProblemDetail.properties." + property)
                    .exists());
        document.andExpect(jsonPath(notFound + ".content['application/problem+json'].schema['$ref']")
                        .value("#/components/schemas/ProblemDetail"))
                .andExpect(jsonPath(notFound + ".content['*/*']").doesNotExist());
    }

    @Test
    public void successResponsesKeepTheirBodies() throws Exception {
        var cart = "$.paths['/customers/{customerId}/shopping-carts/current'].get.responses";
        mvc.perform(get("/v3/api-docs/shopping_carts"))
                .andExpect(
                        jsonPath(cart + "['200'].content['*/*'].schema['$ref']").value("#/components/schemas/Cart"))
                .andExpect(
                        jsonPath(cart + "['304'].content['*/*'].schema['$ref']").value("#/components/schemas/Cart"))
                .andExpect(jsonPath(cart + "['200'].content['application/problem+json']")
                        .doesNotExist())
                .andExpect(jsonPath(cart + "['304'].content['application/problem+json']")
                        .doesNotExist());
    }

    @Test
    public void theRealErrorBodyMatchesTheDocumentedOne() throws Exception {
        mvc.perform(get("/customers/{customerId}/shopping-carts/current", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.type").doesNotExist())
                .andExpect(content().string(not(containsString(":null"))));
    }

    private JsonNode asyncApi() throws Exception {
        return asyncApiOf(mvc, "shopping_carts");
    }
}
