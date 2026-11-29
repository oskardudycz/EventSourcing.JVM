package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.ConsumersPerQueue;
import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.ecommerce.shop.ShopPages;
import io.eventdriven.ecommerce.shop.ShopPages.LoggedInCustomer;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@RequestMapping("/developer-tools")
public class DeveloperToolsPage {
    private final WorkshopScenario workshopScenario;
    private final SubscriptionFaults subscriptionFaults;
    private final MessageBus messageBus;
    private final FaultTimings timings;

    public DeveloperToolsPage(
            WorkshopScenario workshopScenario,
            SubscriptionFaults subscriptionFaults,
            MessageBus messageBus,
            FaultTimings timings) {
        this.workshopScenario = workshopScenario;
        this.subscriptionFaults = subscriptionFaults;
        this.messageBus = messageBus;
        this.timings = timings;
    }

    @GetMapping
    public String show(
            @CookieValue(name = ShopPages.customerCookie, required = false) @Nullable String cookie, Model model) {
        var customer = LoggedInCustomer.from(cookie);

        model.addAttribute(
                "scenario", workshopScenario.scenario().map(Scenario::name).orElse(null));
        model.addAttribute("switches", workshopScenario.switches());
        model.addAttribute("offersTheSlowView", workshopScenario.offersTheSlowView());
        model.addAttribute("offersTwoConsumersPerQueue", twoConsumersPerQueue().isPresent());
        model.addAttribute(
                "twoConsumersPerQueueOn",
                twoConsumersPerQueue()
                        .map(consumers -> consumers.consumersPerQueue() == 2)
                        .orElse(false));
        model.addAttribute("loggedIn", customer != null);
        model.addAttribute(
                "slowViewOn",
                customer != null
                        && subscriptionFaults.isOn(Scenarios.slowOrderStatuses(
                                customer.customerId().toString(), timings.slowWrite())));
        return "workshop/developer-tools";
    }

    @PostMapping("/faults/{id}")
    public RedirectView switchFault(@PathVariable String id, @RequestParam boolean on) {
        try {
            if (on) workshopScenario.switchOn(id);
            else workshopScenario.switchOff(id);
        } catch (NoSuchElementException unknown) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, unknown.getMessage());
        }

        return redirectTo("/developer-tools");
    }

    @PostMapping("/slow-view")
    public RedirectView switchTheSlowView(
            @CookieValue(name = ShopPages.customerCookie, required = false) @Nullable String cookie,
            @RequestParam boolean on) {
        if (!workshopScenario.offersTheSlowView())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The running scenario offers no slow view");

        var customer = LoggedInCustomer.from(cookie);
        if (customer == null) return redirectTo("/shop/login");

        var slowView = Scenarios.slowOrderStatuses(customer.customerId().toString(), timings.slowWrite());
        if (on) subscriptionFaults.switchOn(slowView);
        else subscriptionFaults.switchOff(slowView);

        return redirectTo("/developer-tools");
    }

    @PostMapping("/two-consumers-per-queue")
    public RedirectView switchTwoConsumersPerQueue(@RequestParam boolean on) {
        var bus = twoConsumersPerQueue()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "The running scenario and bus offer no second consumer per queue"));
        bus.consumersPerQueue(on ? 2 : 1);

        return redirectTo("/developer-tools");
    }

    private Optional<ConsumersPerQueue> twoConsumersPerQueue() {
        return Optional.of(messageBus)
                .filter(ConsumersPerQueue.class::isInstance)
                .map(ConsumersPerQueue.class::cast)
                .filter(bus -> workshopScenario.offersTwoConsumersPerQueue() && bus.supportsMoreThanOne());
    }

    private static RedirectView redirectTo(String path) {
        var redirect = new RedirectView(path, true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        return redirect;
    }
}
