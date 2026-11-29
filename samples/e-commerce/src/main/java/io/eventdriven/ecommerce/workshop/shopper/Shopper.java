package io.eventdriven.ecommerce.workshop.shopper;

import io.eventdriven.ecommerce.shop.DemoProducts;
import io.eventdriven.ecommerce.workshop.Scenario;
import io.eventdriven.ecommerce.workshop.Scenario.NamedCustomer;
import io.eventdriven.ecommerce.workshop.Scenarios;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Shopper {
    public enum Goal {
        PackageSent,
        PackageRejected,
        CardDeclined,
        OutOfStockCanceled,
        PaidOnly,
        CanceledThenPaid,
        CanceledRightAfterCheckout,
        PackageSentAndDeliveredAtOnce,
        PaidAgainAfterTheCaptureFailed
    }

    public record Purchase(String customer, UUID customerId, String orderTail, Goal goal, boolean failed) {}

    private static final Logger logger = LoggerFactory.getLogger(Shopper.class);
    private static final long seed = 2026;
    private static final Duration shortestPause = Duration.ofSeconds(10);
    private static final Duration longestPause = Duration.ofSeconds(20);
    private static final int purchasesInACycle = 20;
    private static final Duration polling = Duration.ofMillis(50);
    private static final Duration patienceWithTheShop = Duration.ofMinutes(1);

    private final ShopClient shop;
    private final Optional<Scenario> scenario;
    private final Supplier<Instant> now;
    private final Random random = new Random(seed);
    private final List<Visit> visits = new ArrayList<>();
    private final List<Visit> checkedOut = new CopyOnWriteArrayList<>();
    private final Map<NamedCustomer, Integer> namedVisits = new HashMap<>();
    private @Nullable Instant startedAt;
    private @Nullable Instant nextBackgroundAt;
    private int backgroundCustomers;

    public Shopper(ShopClient shop, Optional<Scenario> scenario, Supplier<Instant> now) {
        this.shop = shop;
        this.scenario = scenario;
        this.now = now;
    }

    public static void main(String[] args) throws InterruptedException {
        var shopUrl = URI.create(Optional.ofNullable(System.getenv("SHOP_URL")).orElse("http://localhost:8080"));
        var scenario = Optional.ofNullable(System.getenv("WORKSHOP_SCENARIO"))
                .filter(name -> !name.isBlank())
                .map(name -> Scenarios.named(name.strip()));
        var shop = new ShopClient(shopUrl);
        var shopper = new Shopper(shop, scenario, Instant::now);

        logger.info("The shopper waits for the shop at {}", shopUrl);
        while (!shopper.shopAnswers()) Thread.sleep(polling);

        logger.info(
                "The shopper starts shopping{}",
                scenario.map(running -> " with the customers of scenario " + running.name())
                        .orElse(""));
        while (shop.answeredSince(Instant.now().minus(patienceWithTheShop))) {
            shopper.runDue();
            Thread.sleep(polling);
        }
        logger.info("The shop stopped answering, so the shopper stops");
    }

    public void runDue() {
        var at = now.get();
        if (startedAt == null) {
            startedAt = at;
            nextBackgroundAt = at;
        }

        while (!at.isBefore(nextBackgroundAt)) {
            visits.add(backgroundCustomer(nextBackgroundAt));
            nextBackgroundAt = nextBackgroundAt.plus(pause());
        }

        scenario.map(Scenario::customers).orElse(List.of()).forEach(customer -> startIfDue(customer, at));

        for (var visit : List.copyOf(visits)) {
            if (!visit.isDueAt(at)) continue;

            try {
                visit.act(at);
            } catch (RuntimeException failed) {
                logger.warn("{} stopped shopping: {}", visit.name(), failed.getMessage());
                visit.fail();
            }

            if (visit.hasCheckedOut() && !checkedOut.contains(visit)) checkedOut.add(visit);
        }
        visits.removeIf(Visit::isOver);
    }

    public List<Purchase> purchases() {
        return checkedOut.stream()
                .map(visit -> new Purchase(
                        visit.name(), visit.customerId(), visit.orderTail(), visit.goal(), visit.hasFailed()))
                .toList();
    }

    private boolean shopAnswers() {
        try {
            return shop.get("/shop/login").status() == 200;
        } catch (RuntimeException notYet) {
            return false;
        }
    }

    private Visit backgroundCustomer(Instant at) {
        var number = backgroundCustomers++;
        var goal = switch (number % purchasesInACycle) {
            case 4 -> Goal.CardDeclined;
            case 9 -> Goal.OutOfStockCanceled;
            case 14 -> Goal.PackageRejected;
            default -> Goal.PackageSent;
        };
        var product = goal == Goal.OutOfStockCanceled ? DemoProducts.soldOut() : inStock();

        return new Visit(shop, "Shopper %d".formatted(number + 1), false, goal, product.id(), at);
    }

    private void startIfDue(NamedCustomer customer, Instant at) {
        var started = namedVisits.getOrDefault(customer, 0);
        if (started > 0 && customer.buysAgainEvery() == null) return;

        var dueAt = startedAt
                .plus(customer.moment())
                .plus(
                        customer.buysAgainEvery() == null
                                ? Duration.ZERO
                                : customer.buysAgainEvery().multipliedBy(started));
        if (at.isBefore(dueAt)) return;

        namedVisits.put(customer, started + 1);
        visits.add(new Visit(
                shop,
                customer.name(),
                true,
                goalOf(customer.plays()),
                DemoProducts.all().getFirst().id(),
                at));
    }

    private static Goal goalOf(Scenario.Plays plays) {
        return switch (plays) {
            case BuysPaysAndGetsThePackageSent -> Goal.PackageSent;
            case BuysAndPays -> Goal.PaidOnly;
            case CancelsAndThenPays -> Goal.CanceledThenPaid;
            case CancelsRightAfterCheckout -> Goal.CanceledRightAfterCheckout;
            case BuysPaysAndGetsThePackageSentAndDeliveredAtOnce -> Goal.PackageSentAndDeliveredAtOnce;
            case PaysAgainAfterTheCaptureFailed -> Goal.PaidAgainAfterTheCaptureFailed;
        };
    }

    private DemoProducts.Product inStock() {
        var products = DemoProducts.all().stream()
                .filter(product -> !product.equals(DemoProducts.soldOut()))
                .toList();

        return products.get(random.nextInt(products.size()));
    }

    private Duration pause() {
        return shortestPause.plusMillis(
                (long) (random.nextDouble() * longestPause.minus(shortestPause).toMillis()));
    }
}
