package io.eventdriven.ecommerce.workshop;

import io.eventdriven.ecommerce.shop.ShopPages;
import io.eventdriven.ecommerce.shop.ShopPages.LoggedInCustomer;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequestMapping("/shop/named-customers")
public class NamedCustomerLogin {
    private final WorkshopScenario workshopScenario;

    public NamedCustomerLogin(WorkshopScenario workshopScenario) {
        this.workshopScenario = workshopScenario;
    }

    @PostMapping("/login")
    public String logIn(@RequestParam String name, HttpServletResponse response) {
        var customer = workshopScenario
                .scenario()
                .flatMap(scenario -> scenario.customer(name))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "The running scenario has no named customer '%s'".formatted(name)));

        return ShopPages.logIn(new LoggedInCustomer(customer.id(), customer.name()), response);
    }
}
