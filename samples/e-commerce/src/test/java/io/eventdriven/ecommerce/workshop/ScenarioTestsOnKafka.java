package io.eventdriven.ecommerce.workshop;

import org.junit.jupiter.api.Nested;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.NestedTestConfiguration;

@DirtiesContext
@NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
public class ScenarioTestsOnKafka extends ScenarioSpecification {
    @Nested
    class InTools extends ToolsScenarioTests {}

    @Nested
    class InIntegration extends IntegrationScenarioTests {}

    @Nested
    class InObservability extends ObservabilityScenarioTests {}

    @Nested
    class InIdempotency extends IdempotencyScenarioTests {}

    @Nested
    class InDeliveryGuarantees extends DeliveryGuaranteesScenarioTests {}

    @Nested
    class InConcurrencyAndConsistency extends ConcurrencyScenarioTests {}

    @Nested
    class InOrdering extends OrderingScenarioTests {}

    @Nested
    class InCompensationAndDeadlines extends CompensationScenarioTests {}

    @Nested
    class InIncident01 extends IncidentScenarioTests.Incident01 {}

    @Nested
    class InIncident02 extends IncidentScenarioTests.Incident02 {}

    @Nested
    class InIncident03 extends IncidentScenarioTests.Incident03 {}

    @Nested
    class InIncident04 extends IncidentScenarioTests.Incident04 {}

    @Nested
    class InIncident05 extends IncidentScenarioTests.Incident05 {}

    @Nested
    class InIncident06 extends IncidentScenarioTests.Incident06 {}
}
