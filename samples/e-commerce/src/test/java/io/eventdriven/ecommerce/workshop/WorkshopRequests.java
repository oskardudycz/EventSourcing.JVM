package io.eventdriven.ecommerce.workshop;

import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import org.springframework.http.MediaType;

public final class WorkshopRequests {
    public static final String developerTools = "/developer-tools";

    private WorkshopRequests() {}

    public static TestRequest developerToolsPage() {
        return request -> request.get().uri(developerTools);
    }

    public static TestRequest switchFault(String id, boolean on) {
        return request -> request.post()
                .uri(developerTools + "/faults/{id}", id)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }

    public static TestRequest switchTwoConsumersPerQueue(boolean on) {
        return request -> request.post()
                .uri(developerTools + "/two-consumers-per-queue")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }

    public static TestRequest logInAsNamedCustomer(String name) {
        return request -> request.post()
                .uri("/shop/named-customers/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("name=" + name);
    }
}
