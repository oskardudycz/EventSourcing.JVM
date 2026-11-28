package io.eventdriven.ecommerce;

import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.eventstore.SubscriptionProgress;
import io.eventdriven.core.eventstore.faults.FaultyEventStore;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.EventMatch;
import io.eventdriven.core.eventstore.faults.SubscriptionFaults.FailEveryWrite;
import io.eventdriven.core.eventstore.inmemory.InMemoryEventStore;
import io.eventdriven.core.eventstore.kurrentdb.KurrentDBEventStore;
import io.eventdriven.core.eventstore.postgresql.PostgreSQLEventStore;
import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageQueue;
import io.eventdriven.core.messaging.faults.FaultyMessageBus;
import io.eventdriven.core.messaging.inmemory.InMemoryMessageBus;
import io.eventdriven.core.messaging.kafka.KafkaMessageBus;
import io.eventdriven.core.messaging.rabbitmq.RabbitMQMessageBus;
import io.eventdriven.core.projections.LongPolling;
import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.orders.OrderCommand.RecordOrderPaymentAuthorization;
import io.eventdriven.ecommerce.orders.OrderCommand.RecordOrderPaymentFailure;
import io.eventdriven.ecommerce.orders.OrderFacade;
import io.eventdriven.ecommerce.orders.pending.PendingOrder;
import io.eventdriven.ecommerce.orders.pending.PendingOrderRepository;
import io.eventdriven.ecommerce.payments.Payment;
import io.eventdriven.ecommerce.payments.PaymentCommand.ConfirmPaymentAuthorization;
import io.eventdriven.ecommerce.payments.PaymentCommand.TimeOutPayment;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentAuthorized;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentFailed;
import io.eventdriven.ecommerce.shipments.Shipment;
import io.eventdriven.ecommerce.shipments.ShipmentCommand.RequestFulfillment;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCartsConfig;
import io.eventdriven.ecommerce.shoppingcarts.external.ShoppingCartExternalEvent;
import io.eventdriven.ecommerce.shoppingcarts.productitems.PricedProductItem;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import io.eventdriven.testing.logging.CapturedLogs;
import io.eventdriven.testing.messaging.kafka.KafkaTopics;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQManagement;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQQueues;
import io.eventdriven.testing.tracing.FinishedSpans;
import io.eventdriven.testing.tracing.InMemorySpansConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

public class ECommerceSettingsTests {
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "messaging.bus | kafak | in-memory, kafka, rabbitmq",
                "eventstore.type | kurentdb | in-memory, kurrentdb, postgresql",
                "projections.database | mysql | h2, postgresql",
                "workshop.scenario | corelation | tools, correlation, idempotency, delivery-guarantees, concurrency-and-consistency, compensation-and-deadlines, tests, incident-01, incident-02, incident-03, incident-04, incident-05, incident-06"
            })
    public void startFailsNamingTheSettingAndItsAllowedValues(String setting, String value, String allowedValues) {
        var application = new SpringApplicationBuilder(Application.class)
                .web(WebApplicationType.NONE)
                .profiles("in-memory")
                .properties("logging.level.org.springframework.boot.SpringApplication=OFF");

        assertThatThrownBy(() -> application.run("--" + setting + "=" + value))
                .rootCause()
                .hasMessageContaining(setting)
                .hasMessageContaining(allowedValues);
    }

    @DirtiesContext
    @SpringBootTest(properties = "eventstore.type=kurrentdb")
    @ActiveProfiles("in-memory")
    public static class KurrentDBEventStoreSetting {
        @DynamicPropertySource
        static void kurrentDB(DynamicPropertyRegistry registry) {
            registry.add("kurrentdb.connectionstring", TestDatabases::kurrentDBConnectionString);
        }

        @Autowired
        private EventStore eventStore;

        @Test
        public void kurrentDBSettingSelectsTheKurrentDBEventStore() {
            assertThat(eventStore)
                    .isInstanceOfSatisfying(
                            FaultyEventStore.class,
                            store -> assertThat(store.decorated()).isInstanceOf(KurrentDBEventStore.class));
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = "messaging.bus=kafka")
    @ActiveProfiles("in-memory")
    public static class KafkaMessageBusSetting {
        @DynamicPropertySource
        static void kafka(DynamicPropertyRegistry registry) {
            registry.add("spring.kafka.bootstrap-servers", TestDatabases::kafkaBootstrapServers);
        }

        @Autowired
        private MessageBus messageBus;

        @Test
        public void kafkaSettingSelectsTheKafkaMessageBusAndDeclaresTheModulesChannels() {
            assertThat(messageBus)
                    .isInstanceOfSatisfying(
                            FaultyMessageBus.class,
                            bus -> assertThat(bus.decorated()).isInstanceOf(KafkaMessageBus.class));
            assertThat(KafkaTopics.namesContaining(TestDatabases.kafkaBootstrapServers(), "payments-"))
                    .contains("payments-requests", "payments-responses", "payments-internal");
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = "messaging.bus=rabbitmq")
    @ActiveProfiles("in-memory")
    public static class RabbitMQMessageBusSetting {
        @DynamicPropertySource
        static void rabbitMQ(DynamicPropertyRegistry registry) {
            TestDatabases.addRabbitMQ(registry, TestDatabases.rabbitMQ());
        }

        @Autowired
        private MessageBus messageBus;

        @Test
        public void rabbitMQSettingSelectsTheRabbitMQMessageBusAndDeclaresTheModulesChannels() {
            assertThat(messageBus)
                    .isInstanceOfSatisfying(
                            FaultyMessageBus.class,
                            bus -> assertThat(bus.decorated()).isInstanceOf(RabbitMQMessageBus.class));
            assertThat(new RabbitMQManagement(TestDatabases.rabbitMQ()).exchangeNames())
                    .contains("payments-requests", "payments-responses", "payments-internal");
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = {"messaging.bus=rabbitmq", "messaging.retry.initial-interval=10ms"})
    @ActiveProfiles("in-memory")
    public static class RabbitMQDeadLettering {
        private static final String queue =
                "dead-lettering-" + UUID.randomUUID().toString().substring(0, 8);

        @TestConfiguration
        static class DeadLetteringQueue {
            @Bean
            static MessageQueue deadLetteringQueue() {
                return new MessageQueue(queue, ShoppingCartsConfig.external, "#");
            }
        }

        @DynamicPropertySource
        static void rabbitMQ(DynamicPropertyRegistry registry) {
            TestDatabases.addRabbitMQ(registry, TestDatabases.rabbitMQ());
        }

        @Autowired
        private MessageBus messageBus;

        @Autowired
        private MeterRegistry meters;

        @Test
        public void failingHandlerIsCalledOnceMoreThanTheRetriesAndDeadLettered() {
            var connection = TestDatabases.rabbitMQ();
            var attempts = new AtomicInteger();
            messageBus.subscribe(queue, ShoppingCartExternalEvent.ShoppingCartCheckedOut.class, event -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("Nobody can take the checkout");
            });

            try (var queues = new RabbitMQQueues(connection)) {
                messageBus.publish(List.of(new ShoppingCartExternalEvent.ShoppingCartCheckedOut(
                        ShoppingCart.Id.of(UUID.randomUUID(), 1),
                        UUID.randomUUID(),
                        new PricedProductItem[0],
                        0,
                        OffsetDateTime.now())));

                assertThat(queues.receiveAll(queue + "-dlq", 1)).hasSize(1);
            } finally {
                new RabbitMQManagement(connection).deleteContaining(queue);
            }

            assertThat(attempts).hasValue(3);
            assertThat(meters.counter(
                                    RabbitMQMessageBus.DEAD_LETTERED,
                                    "message.type",
                                    ShoppingCartExternalEvent.ShoppingCartCheckedOut.class.getName(),
                                    "messaging.destination.name",
                                    queue)
                            .count())
                    .isEqualTo(1);
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = {"messaging.bus=kafka", "messaging.retry.initial-interval=10ms"})
    @ActiveProfiles("in-memory")
    @AutoConfigureTracing
    @Import(InMemorySpansConfiguration.class)
    public static class KafkaDeadLettering {
        private static final String queue =
                "dead-lettering-" + UUID.randomUUID().toString().substring(0, 8);

        @TestConfiguration
        static class DeadLetteringQueue {
            @Bean
            static MessageQueue deadLetteringQueue() {
                return new MessageQueue(queue, ShoppingCartsConfig.external, "#");
            }
        }

        @DynamicPropertySource
        static void kafka(DynamicPropertyRegistry registry) {
            registry.add("spring.kafka.bootstrap-servers", TestDatabases::kafkaBootstrapServers);
        }

        @Autowired
        private MessageBus messageBus;

        @Autowired
        private Tracer tracer;

        @Autowired
        private FinishedSpans spans;

        @Test
        public void deadLetterPublishHasASpanInTheTraceAndTheHandlerIsRetried() {
            var attempts = new AtomicInteger();
            messageBus.subscribe(queue, ShoppingCartExternalEvent.ShoppingCartCheckedOut.class, event -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("Nobody can take the checkout");
            });
            var publisherSpan = tracer.nextSpan().name("publisher").start();

            try (var _ = tracer.withSpan(publisherSpan)) {
                messageBus.publish(List.of(new ShoppingCartExternalEvent.ShoppingCartCheckedOut(
                        ShoppingCart.Id.of(UUID.randomUUID(), 1),
                        UUID.randomUUID(),
                        new PricedProductItem[0],
                        0,
                        OffsetDateTime.now())));
            } finally {
                publisherSpan.end();
            }

            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                            .anySatisfy(span -> {
                                assertThat(span.getName()).contains(queue + "-dlt");
                                assertThat(span.getSpanContext().getTraceId())
                                        .isEqualTo(publisherSpan.context().traceId());
                            }));
            assertThat(attempts.get()).isGreaterThanOrEqualTo(3);
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = "eventstore.type=postgresql")
    @ActiveProfiles("in-memory")
    public static class PostgreSQLEventStoreWithProjectionsOnH2 {
        @DynamicPropertySource
        static void postgreSQL(DynamicPropertyRegistry registry) {
            var postgreSQL = TestDatabases.newPostgreSQLDatabase();

            TestDatabases.addPostgreSQLEventStore(registry, postgreSQL);
        }

        @Autowired
        private EventStore eventStore;

        @Autowired
        private Environment environment;

        @Test
        public void postgreSQLEventStoreRunsWithProjectionsOnH2() {
            var streamId = "ShoppingCart-%s".formatted(UUID.randomUUID());

            var result = eventStore.append(streamId, new Opened("cart"));

            assertThat(environment.getProperty("projections.database")).isEqualTo("h2");
            assertThat(eventStore)
                    .isInstanceOfSatisfying(
                            FaultyEventStore.class,
                            store -> assertThat(store.decorated()).isInstanceOf(PostgreSQLEventStore.class));
            assertThat(result.succeeded()).isTrue();
        }

        record Opened(String cartId) {}
    }

    @SpringBootTest
    @ActiveProfiles("in-memory")
    public static class InMemoryProfile {
        @Autowired
        private MessageBus messageBus;

        @Autowired
        private EventStore eventStore;

        @Autowired
        private Environment environment;

        @Autowired
        private PendingOrderRepository pendingOrderRepository;

        @Autowired
        private DataSource dataSource;

        @Test
        public void inMemoryProfileSelectsTheInMemoryBusAndStore() {
            assertThat(environment.getProperty("messaging.bus")).isEqualTo("in-memory");
            assertThat(environment.getProperty("eventstore.type")).isEqualTo("in-memory");
            assertThat(messageBus)
                    .isInstanceOfSatisfying(
                            FaultyMessageBus.class,
                            bus -> assertThat(bus.decorated()).isInstanceOf(InMemoryMessageBus.class));
            assertThat(eventStore)
                    .isInstanceOfSatisfying(
                            FaultyEventStore.class,
                            store -> assertThat(store.decorated()).isInstanceOf(InMemoryEventStore.class));
        }

        @Test
        public void inMemoryProfileStoresProjectionsInH2() throws SQLException {
            assertThat(environment.getProperty("projections.database")).isEqualTo("h2");
            var orderId = Order.Id.of(UUID.randomUUID());

            pendingOrderRepository.save(new PendingOrder(orderId));

            assertThat(pendingOrderRepository.findById(orderId)).isPresent();
            try (var connection = dataSource.getConnection()) {
                assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("H2");
            }
        }
    }

    @DirtiesContext
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "server.tomcat.threads.max=1")
    @ActiveProfiles("in-memory")
    public static class RequestThreads {
        @LocalServerPort
        private int port;

        @Test
        public void aRequestWaitingForAViewDoesNotHoldBackOtherRequests() throws Exception {
            var customerId = UUID.randomUUID();
            var orders = get("/customers/%s/orders".formatted(customerId));
            var http = HttpClient.newHttpClient();
            http.send(orders, HttpResponse.BodyHandlers.discarding());

            var waitingForAView = http.sendAsync(
                    get("/customers/%s/orders/%s".formatted(customerId, UUID.randomUUID())),
                    HttpResponse.BodyHandlers.discarding());
            Thread.sleep(LongPolling.DEADLINE.dividedBy(20));
            var ordersResponse = http.send(orders, HttpResponse.BodyHandlers.discarding());

            assertThat(ordersResponse.statusCode()).isEqualTo(200);
            assertThat(waitingForAView)
                    .as("The request waiting for the view, when the other request was answered")
                    .isNotDone();
            assertThat(waitingForAView.get().statusCode()).isEqualTo(404);
        }

        private HttpRequest get(String path) {
            return HttpRequest.newBuilder(URI.create("http://localhost:%d%s".formatted(port, path)))
                    .GET()
                    .build();
        }
    }

    @DirtiesContext
    @SpringBootTest
    public static class WithNoSettings {
        @DynamicPropertySource
        static void infrastructure(DynamicPropertyRegistry registry) {
            var postgreSQL = TestDatabases.newPostgreSQLDatabase();

            registry.add("spring.kafka.bootstrap-servers", TestDatabases::kafkaBootstrapServers);
            registry.add("kurrentdb.connectionstring", TestDatabases::kurrentDBConnectionString);
            TestDatabases.addProjectionsDatabase(registry, postgreSQL);
        }

        @Autowired
        private MessageBus messageBus;

        @Autowired
        private EventStore eventStore;

        @Autowired
        private DataSource dataSource;

        @Test
        public void withNoSettingsTheApplicationUsesKafkaKurrentDBAndPostgreSQL() throws SQLException {
            assertThat(messageBus)
                    .isInstanceOfSatisfying(
                            FaultyMessageBus.class,
                            bus -> assertThat(bus.decorated()).isInstanceOf(KafkaMessageBus.class));
            assertThat(eventStore)
                    .isInstanceOfSatisfying(
                            FaultyEventStore.class,
                            store -> assertThat(store.decorated()).isInstanceOf(KurrentDBEventStore.class));
            try (var connection = dataSource.getConnection()) {
                assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
            }
        }
    }

    public record Deadlines(Duration paymentValidity, Duration paymentTerms, Set<Duration> workerIntervals) {}

    private static Deadlines deadlinesOf(
            Payment.Validity paymentValidity,
            OrderFacade.PaymentTerms paymentTerms,
            ScheduledTaskHolder scheduledTasks) {
        var now = OffsetDateTime.now();

        return new Deadlines(
                Duration.between(now, paymentValidity.timesOutAt(now)),
                Duration.between(now, paymentTerms.dueAt(now)),
                scheduledTasks.getScheduledTasks().stream()
                        .map(ScheduledTask::getTask)
                        .flatMap(task -> task instanceof FixedRateTask fixedRate
                                ? Stream.of(fixedRate.getIntervalDuration())
                                : Stream.empty())
                        .collect(Collectors.toSet()));
    }

    @DirtiesContext
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {
                "messaging.bus=kafka",
                "eventstore.subscriptions.failed-after-attempts=1",
                "messaging.routing.failed-after-attempts=2"
            })
    @ActiveProfiles("in-memory")
    @AutoConfigureTracing
    public static class FailedAfterAttemptsSettings extends ApiE2ESpecification {
        @DynamicPropertySource
        static void kafka(DynamicPropertyRegistry registry) {
            registry.add("spring.kafka.bootstrap-servers", TestDatabases::kafkaBootstrapServers);
        }

        @Autowired
        private SubscriptionFaults subscriptionFaults;

        @Autowired
        private KafkaMessageBus.FailureHandling kafkaFailureHandling;

        private final UUID customerId = UUID.randomUUID();

        @Test
        public void theFailedAfterAttemptsSettingsAreRead() {
            var cartsFailToWrite = new FailEveryWrite(EventMatch.of("carts", Object.class, customerId.toString()));

            try (var logs = new CapturedLogs(SubscriptionProgress.class)) {
                given((TestAction) () -> subscriptionFaults.switchOn(cartsFailToWrite))
                        .when(addProductItem(customerId, UUID.randomUUID(), 1))
                        .then(
                                expectFailed("carts"),
                                outcome -> assertThat(logs.messages())
                                        .anySatisfy(message -> assertThat(message)
                                                .startsWith("Subscription 'carts' is failed on the event at")
                                                .endsWith("after 1 attempts; it keeps retrying it")),
                                outcome -> assertThat(kafkaFailureHandling.routingFailedAfterAttempts())
                                        .isEqualTo(2));
            }
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = "workers.scheduled=true")
    @ActiveProfiles({"workshop", "in-memory"})
    public static class WorkshopDeadlines {
        @Autowired
        private Payment.Validity paymentValidity;

        @Autowired
        private OrderFacade.PaymentTerms paymentTerms;

        @Autowired
        private ScheduledTaskHolder scheduledTasks;

        @Test
        public void theWorkshopProfileSetsShortDeadlines() {
            assertThat(deadlinesOf(paymentValidity, paymentTerms, scheduledTasks))
                    .isEqualTo(new Deadlines(
                            Duration.ofMinutes(5), Duration.ofMinutes(10), Set.of(Duration.ofSeconds(15))));
        }
    }

    @DirtiesContext
    @SpringBootTest(properties = "workers.scheduled=true")
    @ActiveProfiles("in-memory")
    public static class DefaultDeadlines {
        @Autowired
        private Payment.Validity paymentValidity;

        @Autowired
        private OrderFacade.PaymentTerms paymentTerms;

        @Autowired
        private ScheduledTaskHolder scheduledTasks;

        @Test
        public void withoutTheWorkshopProfileTheDeadlinesStayLong() {
            assertThat(deadlinesOf(paymentValidity, paymentTerms, scheduledTasks))
                    .isEqualTo(new Deadlines(Duration.ofHours(24), Duration.ofDays(7), Set.of(Duration.ofMinutes(1))));
        }
    }

    public abstract static class PurchaseDeadlines extends ApiE2ESpecification {
        @Autowired
        private Time time;

        private final UUID customerId = UUID.randomUUID();
        private final ShoppingCart.Id cartId = ShoppingCart.Id.of(customerId, 1);
        private final Order.Id orderId = Order.Id.derivedFrom(cartId.value());
        private final Payment.Id paymentId = Payment.Id.derivedFrom(orderId.value());
        private final Shipment.Id shipmentId = Shipment.Id.derivedFrom(orderId.value());
        private final TestStep[] orderWithOpenCheckout = {
            addProductItem(customerId, UUID.randomUUID(), 1),
            checkOut(customerId, weakETag(0)),
            payNow(customerId, orderId, paymentId)
        };

        protected abstract Duration paymentValidity();

        protected abstract Duration authorizationHold();

        @Test
        public void aPaymentTimesOutOnceItsValidityPasses() {
            var timedOutAt = time.now().plus(paymentValidity());

            given(orderWithOpenCheckout)
                    .when(time.passes(paymentValidity()))
                    .then(expectPublished(
                            new TimeOutPayment(paymentId, timedOutAt),
                            new PaymentFailed(orderId.value(), paymentId, timedOutAt),
                            new RecordOrderPaymentFailure(orderId, paymentId, timedOutAt)));
        }

        @Test
        public void payingOnTheSandboxPageHoldsTheMoneyForTheAuthorizationHold() {
            var now = time.now();

            given(orderWithOpenCheckout)
                    .when(payOnTheCheckoutPage(paymentId, "4242 4242 4242 4242"))
                    .then(expectPublished(
                            new ConfirmPaymentAuthorization(paymentId, now.plus(authorizationHold())),
                            new PaymentAuthorized(orderId.value(), paymentId, now),
                            new RecordOrderPaymentAuthorization(orderId, paymentId, now),
                            new RequestFulfillment(shipmentId)));
        }

        @Override
        protected boolean isAbout(Object message) {
            return message.toString().contains(customerId.toString());
        }
    }

    @ActiveProfiles({"workshop", "in-memory"})
    @SpringBootTest
    @Import({OutsideWorld.class, RecordedEventsConfiguration.class})
    public static class WorkshopPurchase extends PurchaseDeadlines {
        @Override
        protected Duration paymentValidity() {
            return Duration.ofMinutes(5);
        }

        @Override
        protected Duration authorizationHold() {
            return Duration.ofMinutes(10);
        }
    }

    @ActiveProfiles("in-memory")
    @SpringBootTest
    @Import({OutsideWorld.class, RecordedEventsConfiguration.class})
    public static class DefaultPurchase extends PurchaseDeadlines {
        @Override
        protected Duration paymentValidity() {
            return Duration.ofHours(24);
        }

        @Override
        protected Duration authorizationHold() {
            return Duration.ofDays(7);
        }
    }

    public static class DockerComposeProfiles {
        @Configuration
        static class NoBeans {}

        private static String composeProfilesWith(String... arguments) {
            try (var context = new SpringApplicationBuilder(NoBeans.class)
                    .web(WebApplicationType.NONE)
                    .run(arguments)) {
                return context.getEnvironment().getProperty("spring.docker.compose.profiles.active");
            }
        }

        @Test
        public void workshopProfileStartsTheWorkshopServicesOnEitherBus() {
            assertThat(composeProfilesWith("--spring.profiles.active=workshop", "--messaging.bus=kafka"))
                    .isEqualTo("workshop-services");
            assertThat(composeProfilesWith("--spring.profiles.active=workshop", "--messaging.bus=rabbitmq"))
                    .isEqualTo("workshop-services");
        }

        @Test
        public void kafkaBusStartsTheSampleServicesOnly() {
            assertThat(composeProfilesWith("--messaging.bus=kafka")).isEqualTo("sample,kafka");
        }

        @Test
        public void rabbitMQBusAddsTheRabbitMQComposeProfile() {
            assertThat(composeProfilesWith("--messaging.bus=rabbitmq")).isEqualTo("sample,rabbitmq");
        }

        @Test
        public void inMemoryProfileStartsWithoutDockerCompose() {
            var application = new SpringApplicationBuilder(Application.class)
                    .web(WebApplicationType.NONE)
                    .profiles("in-memory")
                    .properties("spring.docker.compose.skip.in-tests=false");

            try (var context = application.run()) {
                assertThat(context.getEnvironment().getProperty("spring.docker.compose.enabled"))
                        .isEqualTo("false");
                assertThat(context.getBean(MessageBus.class))
                        .isInstanceOfSatisfying(
                                FaultyMessageBus.class,
                                bus -> assertThat(bus.decorated()).isInstanceOf(InMemoryMessageBus.class));
            }
        }
    }
}
