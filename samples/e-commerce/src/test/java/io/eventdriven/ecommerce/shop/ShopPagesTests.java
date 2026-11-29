package io.eventdriven.ecommerce.shop;

import static io.eventdriven.ecommerce.shop.ShopRequests.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.FOUND;
import static org.springframework.http.HttpStatus.OK;

import io.eventdriven.testing.api.ApiE2ESpecification;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("in-memory")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class ShopPagesTests extends ApiE2ESpecification {
    private static final String marty = "Marty McFly";

    @Nested
    public class LoggingIn {
        @Test
        public void aVisitorWhoIsNotLoggedInIsSentToTheLogin() {
            given().when(openShop()).then(expectResponse(FOUND, redirectsTo("/shop/login")));
        }

        @Test
        public void theLoginPageAsksForTheCustomersName() {
            given().when(loginPage()).then(expectResponse(OK, htmlContaining("Your name", "Log in")));
        }

        @Test
        public void loggingInOpensTheProductsPageAndRemembersTheCustomer() {
            given().when(logIn(marty))
                    .then(expectResponse(
                            FOUND,
                            satisfying(response -> assertThat(response.headers().getLocation())
                                    .isNotNull()
                                    .satisfies(location -> assertThat(location.getRawPath())
                                            .matches("/shop/customers/[0-9a-f-]{36}/products"))),
                            settingCookie("customer=")));
        }

        @Test
        public void loggingInTwiceUnderOneNameGivesTwoCustomers() {
            var firstBrowser = new ShopVisitor(restTestClient);
            var secondBrowser = new ShopVisitor(restTestClient);

            given(firstBrowser.logsInAs("Chloe"))
                    .when(secondBrowser.logsInAs("Chloe"))
                    .then(outcome -> assertThat(List.of(firstBrowser.customerId(), secondBrowser.customerId()))
                            .doesNotHaveDuplicates()
                            .doesNotContain(UUID.nameUUIDFromBytes("chloe".getBytes(UTF_8)))
                            .allSatisfy(customerId -> assertThat(customerId.version())
                                    .as("UUID version")
                                    .isEqualTo(4)));
        }

        @Test
        public void aCustomerComingBackInTheSameBrowserKeepsTheirId() {
            var chloe = new ShopVisitor(restTestClient);

            given(chloe.logsInAs("Chloe"))
                    .when(chloe.comesBack())
                    .then(expectResponse(
                            FOUND,
                            satisfying(response -> assertThat(
                                            response.headers().getLocation().getRawPath())
                                    .isEqualTo(chloe.productsPage()))));
        }

        @Test
        public void aCustomerComingBackFindsTheirCart() {
            var chloe = new ShopVisitor(restTestClient);

            given(
                            chloe.logsInAs("Chloe"),
                            chloe.addsToCart(DemoProducts.all().getFirst().id()),
                            chloe.comesBack())
                    .when(chloe.opensTheirProducts())
                    .then(expectResponse(OK, htmlContaining("Cart (1)")));
        }

        @Test
        public void theLoginCookieOutlivesTheBrowserSession() {
            given().when(logIn(marty)).then(expectResponse(FOUND, settingCookie("customer=", "Max-Age=2592000")));
        }

        @Test
        public void aCookieWithoutACustomerIdSendsTheVisitorToTheLogin() {
            given().when(openShopWithCookie("Marty")).then(expectResponse(FOUND, redirectsTo("/shop/login")));
        }

        @Test
        public void aCookieWhoseCustomerIdIsNotAnIdSendsTheVisitorToTheLogin() {
            given().when(openShopWithCookie("Marty:McFly")).then(expectResponse(FOUND, redirectsTo("/shop/login")));
        }
    }

    @Nested
    public class Header {
        @Test
        public void theHeaderShowsWhoIsLoggedInAndHowToLogOut() {
            var customer = new ShopVisitor(restTestClient);

            given(customer.logsInAs(marty))
                    .when(customer.opensTheirProducts())
                    .then(expectResponse(OK, htmlContaining(marty, "Log out")));
        }

        @Test
        public void theHeaderLinksTheOrdersAndTheDeveloperTools() {
            var customer = new ShopVisitor(restTestClient);

            given(customer.logsInAs(marty))
                    .when(customer.opensTheirProducts())
                    .then(expectResponse(
                            OK,
                            satisfying(response -> assertThat(response.body())
                                    .contains("/shop/customers/%s/orders".formatted(customer.customerId()))),
                            htmlContaining(
                                    "Developer tools",
                                    "href=\"http://localhost:3000\"",
                                    "href=\"/swagger-ui/index.html\"",
                                    "href=\"/springwolf/asyncapi-ui.html\"",
                                    "href=\"http://localhost:3001\"",
                                    "href=\"/sandbox/warehouse\"",
                                    "href=\"/sandbox/payments\"")));
        }
    }

    @Nested
    public class LoggingOut {
        @Test
        public void loggingOutForgetsTheCustomerAndReturnsToTheLogin() {
            given().when(logOut())
                    .then(expectResponse(
                            FOUND,
                            redirectsTo("/shop/login"),
                            settingCookie("customer=;", "Expires=Thu, 01 Jan 1970")));
        }
    }

    private static ResponseExpectation settingCookie(String... parts) {
        return satisfying(response -> assertThat(response.headers().get(HttpHeaders.SET_COOKIE))
                .as("Set-Cookie")
                .anySatisfy(cookie -> assertThat(cookie).contains(parts)));
    }
}
