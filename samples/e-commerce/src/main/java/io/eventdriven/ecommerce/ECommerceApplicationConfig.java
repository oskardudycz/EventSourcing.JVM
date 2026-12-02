package io.eventdriven.ecommerce;

import io.eventdriven.core.configuration.Settings;
import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.faults.FaultyEventStore;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.inmemory.InMemoryEventStore;
import io.eventdriven.core.eventstore.kurrentdb.KurrentDBEventStore;
import io.eventdriven.core.eventstore.postgresql.PostgreSQLEventStore;
import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageChannel;
import io.eventdriven.core.messaging.MessageContext;
import io.eventdriven.core.messaging.MessageFailureStrategy;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.MessageRoutes;
import io.eventdriven.core.messaging.faults.FaultyMessageBus;
import io.eventdriven.core.messaging.faults.MessageFaults;
import io.eventdriven.core.messaging.inmemory.InMemoryMessageBus;
import io.eventdriven.core.messaging.kafka.KafkaMessageBus;
import io.eventdriven.core.messaging.rabbitmq.RabbitMQMessageBus;
import io.eventdriven.core.messaging.versioning.MessageMapping;
import io.eventdriven.core.messaging.versioning.MessageSerializer;
import io.eventdriven.core.messaging.versioning.MessageTypeMapper;
import io.eventdriven.core.processing.RetryBackOff;
import io.eventdriven.core.projections.ProjectionsDatabaseConfig;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.core.time.ClockHolds;
import io.eventdriven.ecommerce.payments.sandbox.SandboxPaymentGateway;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.sandbox.SandboxWarehouse;
import io.eventdriven.ecommerce.shop.DemoProducts;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.log4j.appender.v2_17.OpenTelemetryAppender;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.bind.annotation.GetMapping;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@Import(ProjectionsDatabaseConfig.class)
public class ECommerceApplicationConfig {
    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "workers.scheduled", havingValue = "true", matchIfMissing = true)
    static class ScheduledWorkers {}

    @Bean
    OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("E-Commerce").version("1.0.0"));
    }

    @Bean
    GlobalOperationCustomizer eventCatalogOperationTypes() {
        return (operation, handlerMethod) -> {
            operation.addExtension(
                    "x-eventcatalog-message-type",
                    handlerMethod.hasMethodAnnotation(GetMapping.class) ? "query" : "command");
            return operation;
        };
    }

    @Bean
    InitializingBean openTelemetryLogAppender(OpenTelemetry openTelemetry) {
        return () -> OpenTelemetryAppender.install(openTelemetry);
    }

    @Bean
    Supplier<OffsetDateTime> clock() {
        return OffsetDateTime::now;
    }

    @Bean
    MessageContext messageContext(
            Tracer tracer, ObjectProvider<ObservationRegistry> observations, ObjectProvider<MeterRegistry> meters) {
        return new MessageContext(
                tracer,
                observations.getIfAvailable(() -> ObservationRegistry.NOOP),
                meters.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    CustomerOfTheRequest customerOfTheRequest(MessageContext messageContext) {
        return new CustomerOfTheRequest(messageContext);
    }

    @Bean
    JsonMapper jsonMapper() {
        return MessageSerializer.newJsonMapper()
                .rebuild()
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                .build();
    }

    @Bean
    MessageTypeMapper messageTypeMapper(List<MessageMapping> mappings) {
        return new MessageTypeMapper(mappings);
    }

    @Bean
    MessageSerializer messageSerializer(MessageTypeMapper typeMapper, JsonMapper jsonMapper) {
        return new MessageSerializer(typeMapper, jsonMapper);
    }

    @Bean
    ClockHolds clockHolds(Supplier<OffsetDateTime> clock) {
        return new ClockHolds(clock);
    }

    @Bean
    SubscriptionFaults subscriptionFaults(ClockHolds holds) {
        return new SubscriptionFaults(holds);
    }

    @Bean
    MessageFaults messageFaults(Supplier<OffsetDateTime> clock) {
        return new MessageFaults(clock);
    }

    @Bean
    EventStore eventStore(
            @Value("${eventstore.type}") String type,
            @Value("${kurrentdb.connectionstring}") String kurrentDBConnectionString,
            @Value("${eventstore.postgresql.url}") String postgreSQLUrl,
            @Value("${eventstore.postgresql.username}") String postgreSQLUsername,
            @Value("${eventstore.postgresql.password}") String postgreSQLPassword,
            @Value("${eventstore.subscriptions.retry.initial-interval}") Duration subscriptionRetryInterval,
            @Value("${eventstore.subscriptions.failed-after-attempts}") int failedAfterAttempts,
            @Value("${eventstore.postgresql.poll-interval}") Duration postgreSQLPollInterval,
            MessageContext messageContext,
            MessageSerializer serializer,
            ObjectProvider<ObservationRegistry> observations,
            SubscriptionCheckpoints checkpoints,
            SubscriptionFaults faults) {
        var store = switch (type) {
            case "in-memory" -> new InMemoryEventStore(messageContext, serializer, failedAfterAttempts);
            case "kurrentdb" ->
                KurrentDBEventStore.connectingTo(
                        kurrentDBConnectionString,
                        messageContext,
                        serializer,
                        observations.getObject(),
                        checkpoints,
                        RetryBackOff.exponential(subscriptionRetryInterval),
                        failedAfterAttempts);
            case "postgresql" ->
                PostgreSQLEventStore.connectingTo(
                        postgreSQLUrl,
                        postgreSQLUsername,
                        postgreSQLPassword,
                        messageContext,
                        serializer,
                        checkpoints,
                        RetryBackOff.exponential(subscriptionRetryInterval),
                        failedAfterAttempts,
                        postgreSQLPollInterval);
            default -> throw Settings.unknownValue("eventstore.type", type, "in-memory", "kurrentdb", "postgresql");
        };

        return new FaultyEventStore(store, faults, messageContext);
    }

    @Bean
    @ConditionalOnProperty(name = "messaging.bus", havingValue = "kafka")
    KafkaTemplate<String, byte[]> deadLetterKafkaTemplate(
            @Value("${spring.kafka.bootstrap-servers}") String kafkaBootstrapServers,
            @Value("${messaging.kafka.publish-timeout}") Duration kafkaPublishTimeout) {
        var template = new KafkaTemplate<>(KafkaMessageBus.producerFactory(kafkaBootstrapServers, kafkaPublishTimeout));
        template.setObservationEnabled(true);
        return template;
    }

    @Bean
    @ConditionalOnProperty(name = "messaging.bus", havingValue = "kafka")
    KafkaMessageBus.FailureHandling kafkaFailureHandling(
            @Value("${messaging.retry.initial-interval}") Duration retryInitialInterval,
            @Value("${messaging.routing.retry-interval}") Duration routingRetryInterval,
            @Value("${messaging.routing.failed-after-attempts}") int routingFailedAfterAttempts,
            MeterRegistry meters,
            KafkaTemplate<String, byte[]> deadLetterKafkaTemplate) {
        return new KafkaMessageBus.FailureHandling(
                MessageFailureStrategy.retryUnlessUnreadable(),
                RetryBackOff.exponential(retryInitialInterval),
                meters,
                deadLetterKafkaTemplate,
                routingRetryInterval,
                routingFailedAfterAttempts);
    }

    @Bean
    MessageBus messageBus(
            @Value("${messaging.bus}") String type,
            @Value("${spring.kafka.bootstrap-servers}") String kafkaBootstrapServers,
            @Value("${messaging.kafka.publish-timeout}") Duration kafkaPublishTimeout,
            @Value("${messaging.retry.initial-interval}") Duration retryInitialInterval,
            @Value("${spring.rabbitmq.host}") String rabbitMQHost,
            @Value("${spring.rabbitmq.port}") int rabbitMQPort,
            @Value("${spring.rabbitmq.username}") String rabbitMQUsername,
            @Value("${spring.rabbitmq.password}") String rabbitMQPassword,
            @Value("${messaging.rabbitmq.publish-timeout}") Duration rabbitMQPublishTimeout,
            ApplicationContext applicationContext,
            MessageContext messageContext,
            MessageSerializer serializer,
            ObjectProvider<ObservationRegistry> observations,
            ObjectProvider<MeterRegistry> meters,
            ObjectProvider<KafkaMessageBus.FailureHandling> kafkaFailureHandling,
            List<MessageRoutes> routes,
            List<MessageChannel> channels,
            List<MessageQueue> queues,
            MessageFaults faults,
            ClockHolds holds) {
        var bus = switch (type) {
            case "in-memory" -> new InMemoryMessageBus(messageContext, routes, channels, queues);
            case "kafka" ->
                KafkaMessageBus.connectingTo(
                        kafkaBootstrapServers,
                        messageContext,
                        observations.getObject(),
                        serializer,
                        kafkaPublishTimeout,
                        kafkaFailureHandling.getObject(),
                        routes,
                        channels,
                        queues);
            case "rabbitmq" ->
                RabbitMQMessageBus.connectingTo(
                        rabbitMQHost,
                        rabbitMQPort,
                        rabbitMQUsername,
                        rabbitMQPassword,
                        messageContext,
                        applicationContext,
                        serializer,
                        rabbitMQPublishTimeout,
                        new RabbitMQMessageBus.FailureHandling(
                                MessageFailureStrategy.retryUnlessUnreadable(),
                                RetryBackOff.exponential(retryInitialInterval),
                                meters.getObject()),
                        routes,
                        channels,
                        queues);
            default -> throw Settings.unknownValue("messaging.bus", type, "in-memory", "kafka", "rabbitmq");
        };

        return new FaultyMessageBus(bus, faults, messageContext, holds);
    }

    @Bean
    SandboxPaymentGateway sandboxPaymentGateway(
            MessageBus messageBus,
            MessageContext messageContext,
            Supplier<OffsetDateTime> clock,
            @Value("${sandbox.authorization-hold}") Duration authorizationHold) {
        return new SandboxPaymentGateway(messageBus, messageContext, clock, authorizationHold);
    }

    @Bean
    SandboxWarehouse sandboxWarehouse(MessageBus messageBus, MessageContext messageContext) {
        return new SandboxWarehouse(
                messageBus, messageContext, Set.of(DemoProducts.soldOut().id()));
    }

    @Bean
    BiPredicate<Shipment.Id, Shipment.ProductItem> isProductAvailable(SandboxWarehouse warehouse) {
        return warehouse::isInStock;
    }
}
