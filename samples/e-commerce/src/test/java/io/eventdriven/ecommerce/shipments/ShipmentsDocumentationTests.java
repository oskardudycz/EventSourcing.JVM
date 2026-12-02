package io.eventdriven.ecommerce.shipments;

import static io.eventdriven.testing.documentation.ApiDocuments.*;
import static org.assertj.core.api.Assertions.assertThat;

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
public class ShipmentsDocumentationTests {
    @Autowired
    private MockMvc mvc;

    @Test
    public void shipmentsDocumentsItsRequestsResponsesAndInternalChannels() throws Exception {
        assertThat(channelsOf(asyncApi()))
                .isEqualTo(Map.of(
                        "shipments-requests", Set.of("ReserveStock", "RequestFulfillment", "ReleaseStock"),
                        "shipments-responses", Set.of("StockReserved", "PackageWasSent", "ShipmentFailed"),
                        "shipments-internal", Set.of("ConfirmPackageSent", "RejectFulfillment", "DeliverPackage")));
    }

    @Test
    public void theDocumentHasOnlyTheOperationsOfItsModule() throws Exception {
        assertThat(actionsOf(asyncApi()))
                .isEqualTo(Map.of(
                        "shipments-requests", Set.of("receive"),
                        "shipments-responses", Set.of("send"),
                        "shipments-internal", Set.of("receive")));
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

    private JsonNode asyncApi() throws Exception {
        return asyncApiOf(mvc, "shipments");
    }
}
