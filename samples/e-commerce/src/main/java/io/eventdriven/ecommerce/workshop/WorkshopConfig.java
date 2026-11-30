package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class WorkshopConfig {
    private static final Logger logger = LoggerFactory.getLogger(WorkshopConfig.class);

    @Bean
    FaultTimings faultTimings(
            @Value("${workshop.stock-reserved-delay}") Duration stockReservedDelay,
            @Value("${workshop.slow-send}") Duration slowSend,
            @Value("${workshop.slow-write}") Duration slowWrite) {
        return new FaultTimings(stockReservedDelay, slowSend, slowWrite);
    }

    @Bean
    SequenceGaps sequenceGaps(
            WorkshopScenario scenario,
            ClockHolds clock,
            @Value("${eventstore.type}") String eventStoreType,
            @Value("${eventstore.postgresql.url}") String url,
            @Value("${eventstore.postgresql.username}") String username,
            @Value("${eventstore.postgresql.password}") String password) {
        BooleanSupplier rolling =
                () -> scenario.scenario().map(Scenario::rollsBackAppends).orElse(false)
                        && eventStoreType.equals("postgresql");

        return new SequenceGaps(rolling, clock, url, username, password);
    }

    @Bean
    DatabaseFaults databaseFaults(JdbcTemplate jdbc, EntityManagerFactory viewsAreCreated) {
        return new DatabaseFaults(jdbc);
    }

    @Bean
    WorkshopScenario workshopScenario(
            @Value("${workshop.scenario:}") String name,
            FaultTimings timings,
            MessageFaults messageFaults,
            SubscriptionFaults subscriptionFaults,
            SandboxPaymentGateway paymentGateway,
            SandboxWarehouse warehouse,
            DatabaseFaults databaseFaults) {
        var scenario =
                name.isBlank() ? Optional.<Scenario>empty() : Optional.of(Scenarios.named(name.strip(), timings));
        scenario.ifPresent(running -> logger.info("Workshop scenario '{}' runs", running.name()));

        return new WorkshopScenario(
                scenario, messageFaults, subscriptionFaults, paymentGateway, warehouse, databaseFaults);
    }
}
