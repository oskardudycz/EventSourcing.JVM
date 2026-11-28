package io.eventdriven.ecommerce.shop;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.eventdriven.testing.api.ApiE2ESpecification.TestRequest;
import java.net.URLEncoder;
import org.springframework.http.MediaType;

public final class ShopRequests {
    private ShopRequests() {}

    public static TestRequest openShop() {
        return request -> request.get().uri("/shop");
    }

    public static TestRequest openShopWithCookie(String loginCookie) {
        return request -> request.get().uri("/shop").cookie("customer", loginCookie);
    }

    public static TestRequest loginPage() {
        return request -> request.get().uri("/shop/login");
    }

    public static TestRequest logIn(String name) {
        return request -> request.post()
                .uri("/shop/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("name=" + URLEncoder.encode(name, UTF_8));
    }

    public static TestRequest logOut() {
        return request -> request.post().uri("/shop/logout");
    }
}
