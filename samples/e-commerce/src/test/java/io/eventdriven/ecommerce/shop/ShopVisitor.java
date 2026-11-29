package io.eventdriven.ecommerce.shop;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.testing.api.ApiE2ESpecification.TestAction;
import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import java.net.URI;
import java.net.URLEncoder;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** A person in one browser, over HTTP: keeps the login cookie that the shop sets. */
public class ShopVisitor {
    private static final String loginCookieName = "customer";

    private final RestTestClient client;
    private String loginCookie = "";
    private String productsPage = "";
    private String sessionCookie = "";

    public ShopVisitor(RestTestClient client) {
        this.client = client;
    }

    public TestStep logsInAs(String name) {
        return (TestAction) () -> {
            var result = client.post()
                    .uri("/shop/login")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("name=" + URLEncoder.encode(name, UTF_8))
                    .exchange()
                    .returnResult();
            var cookie = result.getResponseCookies().getFirst(loginCookieName);

            assertThat(cookie).as("The login cookie").isNotNull();
            loginCookie = cookie.getValue();
            productsPage = pathOf(result.getResponseHeaders().getLocation());
        };
    }

    public TestRequest addsToCart(UUID productId) {
        return request -> request.post()
                .uri("/shop/customers/{customerId}/cart/items", customerId())
                .cookie(loginCookieName, loginCookie)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("productId=%s&quantity=1".formatted(productId));
    }

    public TestStep checksOutOnTheCartPage(long version) {
        return (TestAction) () -> {
            var result = client.post()
                    .uri("/shop/customers/{customerId}/cart/checkout", customerId())
                    .cookie(loginCookieName, loginCookie)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("version=" + version)
                    .exchange()
                    .returnResult();
            var session = result.getResponseCookies().getFirst("JSESSIONID");

            sessionCookie = session == null ? "" : session.getValue();
        };
    }

    public TestRequest opensTheCartPage() {
        return request -> request.get()
                .uri("/shop/customers/{customerId}/cart", customerId())
                .cookie(loginCookieName, loginCookie)
                .cookie("JSESSIONID", sessionCookie);
    }

    public TestRequest opensTheDeveloperTools() {
        return request -> request.get().uri("/developer-tools").cookie(loginCookieName, loginCookie);
    }

    public TestRequest switchesTheSlowView(boolean on) {
        return request -> request.post()
                .uri("/developer-tools/slow-view")
                .cookie(loginCookieName, loginCookie)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }

    public TestRequest comesBack() {
        return request -> request.get().uri("/shop").cookie(loginCookieName, loginCookie);
    }

    public TestRequest opensTheirProducts() {
        return request -> request.get().uri(productsPage).cookie(loginCookieName, loginCookie);
    }

    public UUID customerId() {
        assertThat(productsPage).as("The page the login opened").matches("/shop/customers/[^/]+/products");

        return UUID.fromString(productsPage.split("/")[3]);
    }

    public String productsPage() {
        return productsPage;
    }

    private static String pathOf(URI location) {
        assertThat(location).as("Location").isNotNull();

        return location.getRawPath().split(";")[0];
    }
}
