package io.eventdriven.ecommerce.shop;

import static io.eventdriven.ecommerce.shop.ShopRequests.logIn;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addToCartOnPage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.cartPage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOutOnPage;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests;
import io.eventdriven.ecommerce.workshop.WorkshopRequests;
import io.eventdriven.testing.api.ApiE2ESpecification.TestAction;
import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import java.net.URI;
import java.util.UUID;
import java.util.function.Supplier;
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
            var result = logIn(name).apply(client).exchange().returnResult();
            var cookie = result.getResponseCookies().getFirst(loginCookieName);

            assertThat(cookie).as("The login cookie").isNotNull();
            loginCookie = cookie.getValue();
            productsPage = pathOf(result.getResponseHeaders().getLocation());
        };
    }

    public TestRequest addsToCart(UUID productId) {
        return loggedIn(() -> addToCartOnPage(customerId(), productId, 1));
    }

    public TestStep checksOutOnTheCartPage(long version) {
        return (TestAction) () -> {
            var result = loggedIn(() -> checkOutOnPage(customerId(), version))
                    .apply(client)
                    .exchange()
                    .returnResult();
            var session = result.getResponseCookies().getFirst("JSESSIONID");

            sessionCookie = session == null ? "" : session.getValue();
        };
    }

    public TestRequest opensTheCartPage() {
        return request -> loggedIn(() -> cartPage(customerId())).apply(request).cookie("JSESSIONID", sessionCookie);
    }

    public TestRequest opensTheDeveloperTools() {
        return loggedIn(WorkshopRequests::developerToolsPage);
    }

    public TestRequest switchesTheSlowView(boolean on) {
        return request -> request.post()
                .uri("/developer-tools/slow-view")
                .cookie(loginCookieName, loginCookie)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("on=" + on);
    }

    public TestRequest comesBack() {
        return loggedIn(ShopRequests::openShop);
    }

    public TestRequest opensTheirProducts() {
        return loggedIn(() -> ShoppingCartRequests.productsPage(customerId()));
    }

    public UUID customerId() {
        assertThat(productsPage).as("The page the login opened").matches("/shop/customers/[^/]+/products");

        return UUID.fromString(productsPage.split("/")[3]);
    }

    public String productsPage() {
        return productsPage;
    }

    private TestRequest loggedIn(Supplier<TestRequest> request) {
        return client -> request.get().apply(client).cookie(loginCookieName, loginCookie);
    }

    private static String pathOf(URI location) {
        assertThat(location).as("Location").isNotNull();

        return location.getRawPath().split(";")[0];
    }
}
