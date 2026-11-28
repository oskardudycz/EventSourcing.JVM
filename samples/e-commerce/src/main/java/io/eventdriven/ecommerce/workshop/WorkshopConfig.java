package io.eventdriven.ecommerce.workshop;

import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WorkshopConfig {
    private static final Logger logger = LoggerFactory.getLogger(WorkshopConfig.class);

    @Bean
    WorkshopScenario workshopScenario(
            @Value("${workshop.scenario:}") String name,
            MessageFaults messageFaults,
            SubscriptionFaults subscriptionFaults,
            SandboxPaymentGateway paymentGateway,
            SandboxWarehouse warehouse) {
        var scenario = name.isBlank() ? Optional.<Scenario>empty() : Optional.of(Scenarios.named(name.strip()));
        scenario.ifPresent(running -> logger.info("Workshop scenario '{}' runs", running.name()));

        return new WorkshopScenario(scenario, messageFaults, subscriptionFaults, paymentGateway, warehouse);
    }
}
