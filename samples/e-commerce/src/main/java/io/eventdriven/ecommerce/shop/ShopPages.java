package io.eventdriven.ecommerce.shop;

import static java.nio.charset.StandardCharsets.UTF_8;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/shop")
public class ShopPages {
    private static final Duration loginLifetime = Duration.ofDays(30);

    public static final String customerCookie = "customer";

    public record LoggedInCustomer(UUID customerId, String name) {
        public static @Nullable LoggedInCustomer from(@Nullable String cookie) {
            if (cookie == null) return null;

            var value = URLDecoder.decode(cookie, UTF_8).split(":", 2);
            try {
                return value.length == 2 ? new LoggedInCustomer(UUID.fromString(value[0]), value[1]) : null;
            } catch (IllegalArgumentException notACustomerId) {
                return null;
            }
        }

        String cookie() {
            return URLEncoder.encode("%s:%s".formatted(customerId, name), UTF_8);
        }
    }

    @GetMapping
    public String start(@CookieValue(name = customerCookie, required = false) @Nullable String cookie) {
        var customer = LoggedInCustomer.from(cookie);
        if (customer == null) return "redirect:/shop/login";

        return "redirect:/shop/customers/%s/products".formatted(customer.customerId());
    }

    @GetMapping("/login")
    public String login() {
        return "shop/login";
    }

    @PostMapping("/login")
    public String logIn(@RequestParam String name, HttpServletResponse response) {
        if (name.isBlank()) return "redirect:/shop/login";

        return logIn(new LoggedInCustomer(UUID.randomUUID(), name.strip()), response);
    }

    public static String logIn(LoggedInCustomer customer, HttpServletResponse response) {
        var cookie = new Cookie(customerCookie, customer.cookie());
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setMaxAge(Math.toIntExact(loginLifetime.toSeconds()));
        response.addCookie(cookie);

        return "redirect:/shop/customers/%s/products".formatted(customer.customerId());
    }

    @PostMapping("/logout")
    public String logOut(HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();

        var cookie = new Cookie(customerCookie, "");
        cookie.setPath("/");
        cookie.setMaxAge(0);
        response.addCookie(cookie);

        return "redirect:/shop/login";
    }

    @ControllerAdvice(basePackages = "io.eventdriven.ecommerce")
    public static class Layout {
        private final String grafanaUrl;
        private final String eventCatalogUrl;

        public Layout(
                @Value("${shop.grafana-url:http://localhost:3000}") String grafanaUrl,
                @Value("${shop.eventcatalog-url:http://localhost:3001}") String eventCatalogUrl) {
            this.grafanaUrl = grafanaUrl;
            this.eventCatalogUrl = eventCatalogUrl;
        }

        @ModelAttribute("grafanaUrl")
        public String grafanaUrl() {
            return grafanaUrl;
        }

        @ModelAttribute("eventCatalogUrl")
        public String eventCatalogUrl() {
            return eventCatalogUrl;
        }

        @ModelAttribute("customerName")
        public @Nullable String customerName(
                @CookieValue(name = customerCookie, required = false) @Nullable String customer) {
            var loggedIn = LoggedInCustomer.from(customer);
            return loggedIn != null ? loggedIn.name() : null;
        }
    }
}
