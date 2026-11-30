package io.eventdriven.ecommerce.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import io.eventdriven.testing.browser.BrowserE2ESpecification;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** What a customer does in the shop, as steps of a {@link BrowserE2ESpecification}. */
public class Customer {
    private final BrowserE2ESpecification shop;
    public final String name;
    private @Nullable UUID customerId;

    public Customer(BrowserE2ESpecification shop) {
        this(shop, "Marty McFly " + UUID.randomUUID());
    }

    public Customer(BrowserE2ESpecification shop, String name) {
        this.shop = shop;
        this.name = name;
    }

    public UUID customerId() {
        assertThat(customerId)
                .as("The customer id, which the shop gives at login")
                .isNotNull();

        return customerId;
    }

    public String orderTail() {
        return "%s-1".formatted(customerId());
    }

    public String order() {
        return "/shop/customers/%s/orders/%s".formatted(customerId(), orderTail());
    }

    public TestStep logsIn() {
        return shop.inBrowser(page -> {
            typesTheirName(page);
            pressesLogIn(page);
        });
    }

    public TestStep typesTheirName() {
        return shop.inBrowser(this::typesTheirName);
    }

    public TestStep pressesLogIn() {
        return shop.inBrowser(this::pressesLogIn);
    }

    private void typesTheirName(Page page) {
        page.navigate(shop.url("/shop"));
        page.getByLabel("Your name").fill(name);
    }

    private void pressesLogIn(Page page) {
        button(page, "Log in").click();
        page.waitForURL(Pattern.compile(".*/products$"));
        customerId = UUID.fromString(URI.create(page.url()).getPath().split("/")[3]);
    }

    public TestStep addsToCart(int product) {
        return shop.inBrowser(page -> {
            page.navigate(shop.url("/shop/customers/%s/products".formatted(customerId())));
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Add to cart"))
                    .nth(product)
                    .click();
            page.waitForURL(Pattern.compile(".*/cart$"));
        });
    }

    public TestStep checksOut() {
        return shop.inBrowser(page -> {
            button(page, "Check out").click();
            page.waitForURL(Pattern.compile(".*/orders/.*"));
        });
    }

    public TestStep paysNow() {
        return shop.inBrowser(page -> {
            button(page, "Pay now").click();
            page.waitForURL(Pattern.compile(".*/sandbox/checkout/.*"));
        });
    }

    public TestStep paysWithACardThatWorks() {
        return shop.inBrowser(page -> {
            page.locator("#cardNumber").fill("4242 4242 4242 4242");
            payButton(page).click();
            page.waitForURL(Pattern.compile(".*" + Pattern.quote(order()) + "$"));
        });
    }

    public TestStep typesTheTestCard() {
        return shop.inBrowser(page -> page.locator("#cardNumber").fill("4242 4242 4242 4242"));
    }

    public TestStep pays() {
        return shop.inBrowser(page -> {
            payButton(page).click();
            page.waitForURL(Pattern.compile(".*" + Pattern.quote(order()) + "$"));
        });
    }

    public TestStep triesADeclinedCard() {
        return shop.inBrowser(page -> {
            page.locator("#cardNumber").fill("4000 0000 0000 0002");
            payButton(page).click();
        });
    }

    public TestStep waitsUntilTheOrderIs(String progress) {
        return shop.untilThePageShows(progress);
    }

    public TestStep opensTheIdsOfTheOrder() {
        return shop.inBrowser(page -> page.getByText("Show ids").click());
    }

    public TestStep copies(String id) {
        return shop.inBrowser(page -> {
            page.context().grantPermissions(List.of("clipboard-read", "clipboard-write"));
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Copy the " + id + " id"))
                    .click();
        });
    }

    public TestStep waitsForTheOrderPageToRefresh() {
        return shop.inBrowser(page -> {
            for (var refresh = 0; refresh < 2; refresh++)
                page.waitForResponse(response -> response.url().endsWith(order()), () -> {});
        });
    }

    public TestStep opensOrders() {
        return shop.inBrowser(page -> page.getByRole(
                        AriaRole.LINK,
                        new Page.GetByRoleOptions().setName("Orders").setExact(true))
                .click());
    }

    private static com.microsoft.playwright.Locator payButton(Page page) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("^Pay \\$")));
    }

    private static com.microsoft.playwright.Locator button(Page page, String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name));
    }
}
