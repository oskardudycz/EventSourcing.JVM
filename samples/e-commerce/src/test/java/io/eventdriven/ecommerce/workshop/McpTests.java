package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.cancelOrder;
import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.orders.OrderRequests.payNow;
import static io.eventdriven.ecommerce.orders.OrderRequests.retryOrderPayment;
import static io.eventdriven.ecommerce.payments.PaymentRequests.payOnTheCheckoutPage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.deliverPackage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.rejectPackage;
import static io.eventdriven.ecommerce.shipments.ShipmentRequests.sendPackage;
import static io.eventdriven.ecommerce.workshop.AgentConfigs.call;
import static io.eventdriven.ecommerce.workshop.AgentConfigs.connect;
import static io.eventdriven.ecommerce.workshop.AgentConfigs.isError;
import static io.eventdriven.ecommerce.workshop.AgentConfigs.serversOf;
import static io.eventdriven.ecommerce.workshop.WorkshopRequests.switchFault;
import static io.eventdriven.testing.messaging.HeldMessages.theHandlerIsHeld;
import static io.eventdriven.testing.messaging.HeldMessages.theMessageIsDelayed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.faults.FaultyMessageBus;
import io.eventdriven.ecommerce.OutsideWorld;
import io.eventdriven.ecommerce.Time;
import io.eventdriven.ecommerce.orders.OrderCommand.RecordOrderPaymentAuthorization;
import io.eventdriven.ecommerce.orders.OrderFacade;
import io.eventdriven.ecommerce.payments.PaymentFacade;
import io.eventdriven.ecommerce.payments.external.PaymentExternalEvent.PaymentFailed;
import io.eventdriven.ecommerce.shoppingcarts.external.ShoppingCartExternalEvent.ShoppingCartCheckedOut;
import io.eventdriven.ecommerce.workshop.AgentConfigs.Agent;
import io.eventdriven.ecommerce.workshop.AgentConfigs.Transport;
import io.eventdriven.ecommerce.workshop.ScenarioSpecification.Purchase;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.eventdriven.testing.eventstore.RecordedEventsConfiguration;
import io.eventdriven.testing.tracing.InMemorySpansConfiguration;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.File;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.ComposeContainer;

public class McpTests {
    private static final List<String> shippedServers = List.of("grafana", "kafbat", "postgres", "rabbitmq");
    private static final Map<String, String> aToolOf = Map.of(
            "grafana", "search_tempo_traces",
            "kafbat", "getTopicMessagesV2",
            "postgres", "execute_sql",
            "rabbitmq", "rabbitmq_broker_get_messages");

    static final class Services {
        static final WorkshopPorts ports = WorkshopPorts.free();
        private static final String imageTag = "mcp-tests";
        private static final ComposeContainer compose = new ComposeContainer(new File("docker-compose.yml"))
                .withEnv(ports.environment())
                .withEnv("ECOMMERCE_IMAGE_TAG", imageTag)
                .withServices(
                        "postgres",
                        "kafka",
                        "rabbitmq",
                        "otel-lgtm",
                        "kafbat-ui",
                        "grafana-mcp",
                        "postgres-agent-role",
                        "postgres-mcp",
                        "postgres-mcp-bridge",
                        "kafbat-mcp-bridge",
                        "rabbitmq-mcp")
                .withBuild(true)
                .withRemoveVolumes(true)
                .withStartupTimeout(Duration.ofMinutes(5));

        static {
            compose.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                compose.stop();
                DockerClientFactory.instance()
                        .client()
                        .removeImageCmd(RunningWorkshop.RABBITMQ_MCP_IMAGE + ":" + imageTag)
                        .exec();
            }));
        }

        static McpSyncClient connected(Agent agent, String server) {
            var client = await().atMost(Duration.ofMinutes(3))
                    .pollInterval(Duration.ofMillis(50))
                    .ignoreExceptions()
                    .until(() -> connect(serversOf(agent).get(server), ports), connected -> true);
            if (server.equals("rabbitmq"))
                call(
                        client,
                        "rabbitmq_broker_initialize_connection",
                        Map.of(
                                "broker_hostname",
                                "rabbitmq",
                                "port",
                                5672,
                                "use_tls",
                                false,
                                "username",
                                "guest",
                                "password",
                                "guest"));
            return client;
        }

        static void using(String server, Consumer<McpSyncClient> calls) {
            try (var client = connected(Agent.ClaudeCode, server)) {
                calls.accept(client);
            }
        }
    }

    @Test
    public void eachClientsConfigConnectsEveryServer() {
        for (var agent : Agent.values()) {
            assertThat(serversOf(agent)).as(agent.configFile).containsOnlyKeys(shippedServers);

            for (var server : shippedServers) {
                try (var client = Services.connected(agent, server)) {
                    assertThat(client.listTools().tools())
                            .as("tools of %s through %s", server, agent.configFile)
                            .extracting(McpSchema.Tool::name)
                            .contains(aToolOf.get(server));
                }
            }
        }
    }

    @Test
    public void theCodexAndOpenCodeConfigsReachKafbatMcpThroughTheBridge() {
        assertThat(serversOf(Agent.ClaudeCode).get("kafbat").transport()).isEqualTo(Transport.Sse);

        for (var agent : List.of(Agent.Codex, Agent.OpenCode)) {
            var kafbat = serversOf(agent).get("kafbat");
            assertThat(kafbat.transport()).isEqualTo(Transport.StreamableHttp);
            assertThat(kafbat.url().getPort()).as("the bridge's port").isEqualTo(8094);

            try (var client = Services.connected(agent, "kafbat")) {
                assertThat(call(client, "getClusters", Map.of())).contains("e-commerce");
            }
        }
    }

    @Test
    public void aWriteThroughAnyShippedServerIsRefused() {
        for (var agent : Agent.values()) {
            try (var grafana = Services.connected(agent, "grafana");
                    var postgres = Services.connected(agent, "postgres");
                    var kafbat = Services.connected(agent, "kafbat");
                    var rabbitMQ = Services.connected(agent, "rabbitmq")) {
                assertThat(grafana.listTools().tools())
                        .extracting(McpSchema.Tool::name)
                        .doesNotContain("update_dashboard", "create_incident", "create_folder");
                assertThat(call(postgres, "execute_sql", Map.of("sql", "create table agent_notes(note text)")))
                        .startsWith("Error");
                assertThat(isError(
                                kafbat,
                                "createTopic",
                                Map.of(
                                        "clusterName",
                                        "e-commerce",
                                        "topicCreation",
                                        Map.of("name", "agent-notes", "partitions", 1))))
                        .isTrue();
                assertThat(rabbitMQ.listTools().tools())
                        .extracting(McpSchema.Tool::name)
                        .doesNotContain(
                                "rabbitmq_broker_delete_queue",
                                "rabbitmq_broker_purge_queue",
                                "rabbitmq_broker_enqueue");
            }
        }
    }

    @DirtiesContext
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {
                "messaging.bus=kafka",
                "eventstore.type=postgresql",
                "projections.database=postgresql",
                "management.tracing.export.otlp.enabled=true",
                "management.logging.export.otlp.enabled=true",
                "management.otlp.metrics.export.enabled=true",
                "management.otlp.metrics.export.step=5s"
            })
    @AutoConfigureTracing
    @Import({OutsideWorld.class, InMemorySpansConfiguration.class, RecordedEventsConfiguration.class})
    abstract static class OnTheWorkshopServices extends ApiE2ESpecification {
        @Autowired
        protected Time time;

        @Autowired
        protected FaultTimings timings;

        @Autowired
        protected FaultyMessageBus faultyBus;

        @DynamicPropertySource
        static void workshopServices(DynamicPropertyRegistry registry) {
            var ports = Services.ports;
            var database = "jdbc:postgresql://%s:%d/postgres".formatted(ports.host(), ports.postgres());
            var otlp = "http://%s:%d".formatted(ports.host(), ports.otlpHttp());

            registry.add("spring.kafka.bootstrap-servers", () -> "%s:%d".formatted(ports.host(), ports.kafka()));
            registry.add("spring.datasource.url", () -> database);
            registry.add("eventstore.postgresql.url", () -> database);
            registry.add("management.opentelemetry.tracing.export.otlp.endpoint", () -> otlp + "/v1/traces");
            registry.add("management.opentelemetry.logging.export.otlp.endpoint", () -> otlp + "/v1/logs");
            registry.add("management.otlp.metrics.export.url", () -> otlp + "/v1/metrics");
        }

        protected static void eventually(Runnable check) {
            await().atMost(Duration.ofMinutes(2))
                    .pollInterval(Duration.ofMillis(50))
                    .ignoreExceptions()
                    .untilAsserted(check::run);
        }

        protected static String sql(String query) {
            var rows = new String[1];
            Services.using("postgres", client -> rows[0] = call(client, "execute_sql", Map.of("sql", query)));
            return rows[0];
        }

        protected static String traces(String traceQl) {
            var found = new String[1];
            Services.using(
                    "grafana",
                    client -> found[0] =
                            call(client, "search_tempo_traces", Map.of("datasourceUid", "tempo", "query", traceQl)));
            return found[0];
        }

        protected static String logs(String logQl) {
            var found = new String[1];
            Services.using(
                    "grafana",
                    client -> found[0] = call(
                            client,
                            "query_loki_logs",
                            Map.of("datasourceUid", "loki", "logql", logQl, "startRfc3339", "now-1h")));
            return found[0];
        }

        protected static String prometheus(String query) {
            var found = new String[1];
            Services.using(
                    "grafana",
                    client -> found[0] = call(
                            client,
                            "query_prometheus",
                            Map.of(
                                    "datasourceUid",
                                    "prometheus",
                                    "expr",
                                    query,
                                    "queryType",
                                    "instant",
                                    "endTime",
                                    "now")));
            return found[0];
        }

        protected static String topic(String topic, String filter) {
            var found = new String[1];
            Services.using(
                    "kafbat",
                    client -> found[0] = call(
                            client,
                            "getTopicMessagesV2",
                            Map.of(
                                    "clusterName",
                                    "e-commerce",
                                    "topicName",
                                    topic,
                                    "mode",
                                    "EARLIEST",
                                    "stringFilter",
                                    filter,
                                    "limit",
                                    100)));
            return found[0];
        }

        protected static String streamName(Purchase purchase) {
            return OrderFacade.mapToStreamId(purchase.orderId());
        }

        protected static Set<String> traceIdsIn(String searchResult) {
            var ids = new TreeSet<String>();
            var traceId = Pattern.compile("\"traceID\"\\s*:\\s*\"([0-9a-f]+)\"").matcher(searchResult);
            while (traceId.find()) ids.add(traceId.group(1));
            return ids;
        }

        protected static Map<String, Long> messageIdsIn(String records) {
            var messageIds = Pattern.compile("messageId\\\\?\"\\s*:\\s*\\\\?\"([0-9a-f-]{36})")
                    .matcher(records);
            var counts = new TreeMap<String, Long>();
            while (messageIds.find()) counts.merge(messageIds.group(1), 1L, Long::sum);
            return counts;
        }

        protected static long numberOf(String rows, String column) {
            var value = Pattern.compile("'%s': (\\d+)".formatted(column)).matcher(rows);
            assertThat(value.find()).as("%s in %s", column, rows).isTrue();
            return Long.parseLong(value.group(1));
        }
    }

    public static class FindingAPurchase extends OnTheWorkshopServices {
        @Test
        public void theAgentFindsAPurchaseThroughTheShippedServers() {
            var purchase = new Purchase(UUID.randomUUID());

            given(purchase.paid()).when(sendPackage(purchase.orderId())).then(outcome -> {
                eventually(() -> assertThat(
                                traces("{ span.eventdriven.stream.name = \"%s\" }".formatted(streamName(purchase))))
                        .contains("traceID"));
                assertThat(sql("""
                                select stream_id, stream_position, message_type, message_data, message_metadata
                                from messages where stream_id in ('%s', '%s', '%s', '%s') order by global_position
                                """.formatted(purchase.streams().toArray()))).contains(purchase.streams());
                assertThat(sql("select * from order_status where order_id_value = '%s'"
                                .formatted(purchase.orderId().value())))
                        .contains("Completed");
                assertThat(sql("select processor_id, last_processed_position from processor_checkpoints"))
                        .contains("order-statuses", "payments-external");
                for (var channel : List.of(
                        "orders-internal",
                        "payments-requests",
                        "payments-responses",
                        "shipments-requests",
                        "shipments-responses"))
                    assertThat(topic(channel, purchase.orderId().value()))
                            .as("messages on %s", channel)
                            .contains(purchase.orderId().value());
            });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=observability")
    public static class InObservability extends OnTheWorkshopServices {
        private static final Purchase bensPurchase = new Purchase(
                Scenarios.named("observability").customer("Ben").orElseThrow().id());

        @Test
        public void theAgentFindsTheIdsOfAPurchaseAndWhereBensTraceBreaks() {
            var anotherPurchase = new Purchase(UUID.randomUUID());

            given(anotherPurchase.paid(), bensPurchase.waitingForThePayment())
                    .when(payOnTheCheckoutPage(bensPurchase.paymentId(), ScenarioSpecification.card))
                    .then(outcome -> {
                        var ids = sql("""
                                select count(distinct message_metadata->>'correlationId') as correlation_ids
                                from messages
                                where stream_id in ('%s', '%s', '%s', '%s')
                                  and message_type not like '%%ProductItemAddedToShoppingCart'
                                """.formatted(anotherPurchase.streams().toArray()));
                        assertThat(numberOf(ids, "correlation_ids")).as(ids).isEqualTo(2);

                        var payNow = sql("""
                                select message_metadata->>'correlationId' as correlation_id from messages
                                where stream_id = '%s' and message_type like '%%PaymentAuthorized'
                                """.formatted(PaymentFacade.mapToStreamId(bensPurchase.paymentId())));
                        var correlationId = payNow.replaceAll("(?s).*'correlation_id': '([^']+)'.*", "$1");
                        eventually(() -> assertThat(traceIdsIn(traces(
                                        "{ span.messaging.message.correlation_id = \"%s\" }".formatted(correlationId))))
                                .as("traces of Ben's payment")
                                .hasSizeGreaterThan(1));

                        var bensAnswers = topic(
                                "payments-responses", bensPurchase.paymentId().value());
                        var otherAnswers = topic(
                                "payments-responses",
                                anotherPurchase.paymentId().value());
                        assertThat(bensAnswers).contains("messageId", "baggage").doesNotContain("traceparent");
                        assertThat(otherAnswers).contains("traceparent");
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=idempotency")
    public static class InIdempotency extends OnTheWorkshopServices {
        private static final Purchase chloesPurchase = new Purchase(
                Scenarios.named("idempotency").customer("Chloe").orElseThrow().id());

        @Test
        public void theAgentProvesThatARepeatedCommandChangedNothing() {
            var purchase = new Purchase(UUID.randomUUID());
            var lastPosition = "select max(stream_position) as last_position from messages where stream_id = '%s'"
                    .formatted(streamName(purchase));
            var before = new long[1];

            given(purchase.paid())
                    .when(publish(new RecordOrderPaymentAuthorization(
                            purchase.orderId(), purchase.paymentId(), OffsetDateTime.now())))
                    .then(outcome -> before[0] = numberOf(sql(lastPosition), "last_position"));

            given().when(publish(new RecordOrderPaymentAuthorization(
                            purchase.orderId(), purchase.paymentId(), OffsetDateTime.now())))
                    .then(outcome -> {
                        assertThat(numberOf(sql(lastPosition), "last_position")).isEqualTo(before[0]);
                        eventually(() -> assertThat(
                                        traces("{ span.eventdriven.command.type = \"RecordOrderPaymentAuthorization\""
                                                + " && span.eventdriven.stream.name = \"%s\" }"
                                                        .formatted(streamName(purchase))))
                                .contains("traceID"));
                    });
        }

        @Test
        public void theAgentProvesThatALateFailureOfAnOldPaymentChangedNothing() {
            var purchase = new Purchase(UUID.randomUUID());
            var lastPosition = "select max(stream_position) as last_position from messages where stream_id = '%s'"
                    .formatted(streamName(purchase));
            var before = new long[1];

            given(
                            purchase.checkedOut(),
                            time.passes(Duration.ofHours(24)),
                            retryOrderPayment(purchase.customerId(), purchase.orderId()),
                            payNow(purchase.customerId(), purchase.orderId(), purchase.retriedPaymentId()))
                    .when(payOnTheCheckoutPage(purchase.retriedPaymentId(), ScenarioSpecification.card))
                    .then(outcome -> before[0] = numberOf(sql(lastPosition), "last_position"));

            given().when(publish(new PaymentFailed(purchase.orderId().value(), purchase.paymentId(), time.now())))
                    .then(outcome -> assertThat(numberOf(sql(lastPosition), "last_position"))
                            .isEqualTo(before[0]));
        }

        @Test
        public void theAgentProvesThatARepeatedCheckoutPlacedOneOrder() {
            var purchase = new Purchase(UUID.randomUUID());
            var orders = "select count(distinct stream_id) as orders from messages where stream_id like 'Order-%s-%%'"
                    .formatted(purchase.customerId());
            var checkedOut = new Object[1];

            given(purchase.cart())
                    .when(purchase.checkOut())
                    .then(outcome -> checkedOut[0] = outcome.published().stream()
                            .map(envelope -> envelope.message())
                            .filter(message -> message instanceof ShoppingCartCheckedOut)
                            .findFirst()
                            .orElseThrow());

            given().when(publish(checkedOut[0]))
                    .then(outcome -> assertThat(numberOf(sql(orders), "orders")).isEqualTo(1));
        }

        @Test
        public void theAgentProvesThatChloeWasChargedOnce() {
            given(chloesPurchase.paid())
                    .when(sendPackage(chloesPurchase.orderId()))
                    .then(outcome -> {
                        assertThat(sql("""
                                select stream_id, count(*) from messages
                                where message_type like '%PaymentCaptured'
                                group by stream_id having count(*) > 1
                                """)).doesNotStartWith("Error").doesNotContain("Payment-");

                        var authorized = topic(
                                "payments-responses", chloesPurchase.paymentId().value());
                        assertThat(messageIdsIn(authorized))
                                .as("message ids of Chloe's payment answers")
                                .containsValue(2L);
                        eventually(() -> assertThat(
                                        traces("{ span.eventdriven.command.type = \"RecordOrderPaymentAuthorization\""
                                                + " && span.eventdriven.stream.name = \"%s\" }"
                                                        .formatted(streamName(chloesPurchase))))
                                .contains("traceID"));
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=delivery-guarantees")
    public static class InDeliveryGuarantees extends OnTheWorkshopServices {
        private static final Scenario scenario = Scenarios.named("delivery-guarantees");
        private static final Purchase dansPurchase =
                new Purchase(scenario.customer("Dan").orElseThrow().id());
        private static final Purchase evasPurchase =
                new Purchase(scenario.customer("Eva").orElseThrow().id());
        private static final Purchase finnsPurchase =
                new Purchase(scenario.customer("Finn").orElseThrow().id());

        @Test
        public void theAgentFindsWhyDansAuthorizationCameTwice() {
            given(dansPurchase.waitingForThePayment())
                    .when(payOnTheCheckoutPage(dansPurchase.paymentId(), ScenarioSpecification.card))
                    .then(outcome -> {
                        eventually(() -> assertThat(logs("{service_name=\"e-commerce\"} |= \"payments-external\""))
                                .contains("Subscription 'payments-external' failed"));
                        assertThat(sql("select * from processor_checkpoints where processor_id = 'payments-external'"))
                                .contains("payments-external");
                        assertThat(messageIdsIn(topic(
                                        "payments-responses",
                                        dansPurchase.paymentId().value())))
                                .as("message ids of Dan's payment answers")
                                .containsValue(2L);
                    });
        }

        @Test
        public void theAgentReadsEvasDeadLetterWithItsReason() {
            given(evasPurchase.cart())
                    .when(evasPurchase.checkOut())
                    .then(outcome -> assertThat(topic(
                                    "shipments-requests-dlt",
                                    evasPurchase.orderId().value()))
                            .contains("kafka_dlt-exception-message"));
        }

        @Test
        public void theAgentFindsTheEventThatStopsTheOrderStatuses() {
            given(scenario(
                            new TestStep[] {switchFault("finn-order-status-write-fails", true)},
                            finnsPurchase.waitingForThePayment()))
                    .when(payOnTheCheckoutPage(finnsPurchase.paymentId(), ScenarioSpecification.card))
                    .then(expectFailed("order-statuses"), outcome -> {
                        eventually(() -> assertThat(sql("""
                                        select m.stream_id, m.message_type
                                        from messages m join processor_checkpoints c on c.processor_id = 'order-statuses'
                                        where (m.transaction_id, m.global_position)
                                              > (c.last_processed_transaction_id::text::xid8, c.last_processed_position)
                                        order by m.transaction_id, m.global_position
                                        limit 1
                                        """)).contains(streamName(finnsPurchase), "OrderConfirmed"));
                        eventually(() -> assertThat(logs("{service_name=\"e-commerce\"} |= \"order-statuses\""))
                                .contains("Subscription 'order-statuses' failed"));
                    });

            given().when(switchFault("finn-order-status-write-fails", false)).then();
        }

        @Test
        public void theAgentSeesTheForwardersWaitWhileTheBrokerIsUnreachable() {
            var purchase = new Purchase(UUID.randomUUID());
            var checkpointAndHead = """
                    select last_processed_position as checkpoint,
                           (select max(global_position) from messages) as head
                    from processor_checkpoints where processor_id = 'shopping-carts-external'
                    """;
            var anotherPurchase = new Purchase(UUID.randomUUID());
            var checkpointDuring = new long[1];
            var headDuring = new long[1];

            given(new TestStep[] {switchFault("broker-unreachable", true)}, purchase.cart())
                    .when(purchase.checkOut())
                    .then(expectFailed("shopping-carts-external"), outcome -> {
                        var during = sql(checkpointAndHead);
                        checkpointDuring[0] = numberOf(during, "checkpoint");
                        headDuring[0] = numberOf(during, "head");
                        assertThat(checkpointDuring[0])
                                .as("the forwarder's checkpoint during the outage: %s", during)
                                .isLessThan(headDuring[0]);
                    });

            given(ScenarioSpecification.waitingOnlyFor(anotherPurchase.cart(), "carts"))
                    .when(anotherPurchase.checkOut())
                    .then(expectFailed("shopping-carts-external"), outcome -> {
                        var later = sql(checkpointAndHead);
                        assertThat(numberOf(later, "checkpoint")).as(later).isEqualTo(checkpointDuring[0]);
                        assertThat(numberOf(later, "head")).as(later).isGreaterThan(headDuring[0]);
                        eventually(() -> assertThat(
                                        prometheus(
                                                "max by (eventdriven_subscription_name) (eventdriven_subscription_lag_max_milliseconds)"))
                                .contains("shopping-carts-external"));
                        eventually(
                                () -> assertThat(logs("{service_name=\"e-commerce\"} |= \"shopping-carts-external\""))
                                        .contains("Subscription 'shopping-carts-external' failed"));
                    });

            given().when(switchFault("broker-unreachable", false)).then(outcome -> {
                assertThat(numberOf(sql(checkpointAndHead), "checkpoint"))
                        .as("the forwarder's checkpoint after the outage")
                        .isGreaterThan(checkpointDuring[0]);
                assertThat(sql("select count(*) as placed from messages where stream_id = '%s'"
                                .formatted(streamName(purchase))))
                        .doesNotContain("'placed': 0");
                Services.using(
                        "kafbat",
                        client -> assertThat(call(
                                        client,
                                        "getConsumerGroupsPage",
                                        Map.of(
                                                "clusterName",
                                                "e-commerce",
                                                "search",
                                                "orders-shopping_carts-external")))
                                .contains("orders-shopping_carts-external", "consumerLag"));
            });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=ordering")
    public static class InOrdering extends OnTheWorkshopServices {
        private static final Scenario scenario = Scenarios.named("ordering");

        private static Purchase purchaseOf(String name) {
            return new Purchase(scenario.customer(name).orElseThrow().id());
        }

        private String streamOf(Purchase purchase, int index) {
            return purchase.streams().get(index);
        }

        private String eventsOf(String streamId) {
            return sql(
                    "select stream_position, message_type from messages where stream_id = '%s' order by stream_position"
                            .formatted(streamId));
        }

        @Test
        public void theAgentFindsInWhichOrderGabysAnswersCameAndWhyHerOrderWasConfirmed() {
            var gabysPurchase = purchaseOf("Gaby");

            given(scenario(
                            gabysPurchase.cart(),
                            waitingForNothing(gabysPurchase.checkOut()),
                            waitingForNothing(gabysPurchase.untilTheCheckoutSessionIsOpen()),
                            theMessageIsDelayed(faultyBus)))
                    .when(payOnTheCheckoutPage(gabysPurchase.paymentId(), ScenarioSpecification.card))
                    .then(outcome -> {});

            given().when(time.passes(timings.stockReservedDelay())).then(outcome -> {
                var order = eventsOf(streamOf(gabysPurchase, 1));
                assertThat(order.indexOf("OrderPaymentAuthorized"))
                        .isPositive()
                        .isLessThan(order.indexOf("OrderStockReserved"));
                assertThat(order.indexOf("OrderStockReserved")).isLessThan(order.indexOf("OrderConfirmed"));
                for (var handled : List.of("PaymentAuthorized", "StockReserved"))
                    eventually(() -> assertThat(traces("{ name = \"handle %s\" && span.customerId = \"%s\" }"
                                    .formatted(handled, gabysPurchase.customerId())))
                            .contains("traceID"));
            });
        }

        @Test
        public void theAgentFindsThatHugosHoldWasReleasedAndTheMoneyLostRuleIsNotFiring() {
            var hugosPurchase = purchaseOf("Hugo");

            given(
                            hugosPurchase.waitingForThePayment(),
                            cancelOrder(hugosPurchase.customerId(), hugosPurchase.orderId()))
                    .when(payOnTheCheckoutPage(hugosPurchase.paymentId(), ScenarioSpecification.card))
                    .then(outcome -> {
                        assertThat(eventsOf(streamOf(hugosPurchase, 2))).contains("PaymentCanceled");
                        Services.using(
                                "grafana",
                                client -> assertThat(call(client, "alerting_rules_read", Map.of("operation", "list")))
                                        .contains("Money lost"));
                    });
        }

        @Test
        public void theAgentFindsThatIvysProductsAreNoLongerHeld() {
            var ivysPurchase = purchaseOf("Ivy");

            given(scenario(
                            ivysPurchase.cart(),
                            waitingForNothing(ivysPurchase.checkOut()),
                            waitingForNothing(ivysPurchase.untilTheOrderIsPlaced()),
                            waitingForNothing(cancelOrder(ivysPurchase.customerId(), ivysPurchase.orderId())),
                            theMessageIsDelayed(faultyBus)))
                    .when(time.passes(timings.stockReservedDelay()))
                    .then(outcome -> {
                        assertThat(eventsOf(streamOf(ivysPurchase, 3))).contains("StockReserved", "StockReleased");
                        eventually(
                                () -> assertThat(traces("{ name = \"handle ReleaseStock\" && span.customerId = \"%s\" }"
                                                .formatted(ivysPurchase.customerId())))
                                        .contains("traceID"));
                    });
        }

        @Test
        public void theAgentComparesTheCartsStreamWithTheRecordTheOrdersModuleReceivedAndReadsTheStreamPositions() {
            var purchase = new Purchase(UUID.randomUUID());

            given(purchase.cart()).when(purchase.checkOut()).then(outcome -> {
                var cart = sql("select stream_position, message_type from messages where stream_id = '%s'"
                        .formatted(streamOf(purchase, 0)));
                assertThat(cart).contains("ProductItemAddedToShoppingCart", "ShoppingCartCheckedOut");
                assertThat(messageIdsIn(topic(
                                "shopping_carts-external", purchase.cartId().value())))
                        .as("records of the cart's summary event")
                        .hasSize(1);
                assertThat(numberOf(
                                sql("select max(stream_position) - min(stream_position) + 1 - count(*) as missing"
                                        + " from messages where stream_id = '%s'".formatted(streamOf(purchase, 0))),
                                "missing"))
                        .isZero();
            });
        }

        @Test
        public void theAgentFindsWhyIgorsPackageIsDeliveredAfterTheSlowSend() {
            var igorsPurchase = purchaseOf("Igor");

            given(scenario(
                            igorsPurchase.paid(),
                            waitingForNothing(sendPackage(igorsPurchase.orderId())),
                            waitingForNothing(deliverPackage(igorsPurchase.orderId())),
                            theHandlerIsHeld(faultyBus)))
                    .when(time.passes(Duration.ofSeconds(30)))
                    .then(outcome -> {
                        assertThat(eventsOf(streamOf(igorsPurchase, 3)))
                                .containsSubsequence("PackageWasSent", "PackageWasDelivered");
                        for (var handled : List.of("ConfirmPackageSent", "DeliverPackage"))
                            eventually(() -> assertThat(traces("{ name = \"handle %s\" && span.customerId = \"%s\" }"
                                            .formatted(handled, igorsPurchase.customerId())))
                                    .contains("traceID"));
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=compensation-and-deadlines")
    public static class InCompensationAndDeadlines extends OnTheWorkshopServices {
        private static final Scenario scenario = Scenarios.named("compensation-and-deadlines");

        private static Purchase purchaseOf(String name) {
            return new Purchase(scenario.customer(name).orElseThrow().id());
        }

        private String lastEventsOf(String streamId) {
            return sql("select stream_position, message_type, message_data from messages where stream_id = '%s'"
                    .formatted(streamId));
        }

        @Test
        public void theAgentFindsWhyARejectedOrderWasCanceledAndWhatWasReleased() {
            var purchase = new Purchase(UUID.randomUUID());

            given(purchase.paid()).when(rejectPackage(purchase.orderId())).then(outcome -> {
                assertThat(lastEventsOf(purchase.streams().get(1)))
                        .contains("OrderShipmentFailed", "OrderCanceled", "paymentStatus", "shipmentStatus");
                for (var command : List.of("CancelPayment", "ReleaseStock"))
                    eventually(() -> assertThat(traces("{ span.eventdriven.command.type = \"%s\" }".formatted(command)))
                            .contains("traceID"));
            });
        }

        @Test
        public void theAgentFindsWhyJansOrderIsNotCompleted() {
            var jansPurchase = purchaseOf("Jan");

            given(jansPurchase.paid()).when(sendPackage(jansPurchase.orderId())).then(outcome -> {
                assertThat(lastEventsOf(jansPurchase.streams().get(2))).contains("PaymentCaptureFailed");
                assertThat(lastEventsOf(jansPurchase.streams().get(1))).contains("OrderPaymentFailed", "dueAt");
                Services.using(
                        "grafana",
                        client -> assertThat(call(client, "alerting_rules_read", Map.of("operation", "list")))
                                .contains("Capture failed"));
            });
        }

        @Test
        public void theAgentFindsWhyKimsOrderWasCanceled() {
            var kimsPurchase = purchaseOf("Kim");

            given(kimsPurchase.paid()).when(time.passes(Duration.ofDays(7))).then(outcome -> {
                assertThat(lastEventsOf(kimsPurchase.streams().get(2))).contains("captureBefore");
                assertThat(lastEventsOf(kimsPurchase.streams().get(1))).contains("OrderCanceled", "reason");
                eventually(() -> assertThat(traces("{ name = \"handle ExpirePaymentAuthorization\" }"))
                        .contains("traceID"));
            });
        }
    }

    abstract static class OnAnIncident extends OnTheWorkshopServices {
        protected Purchase customersPurchase(String incident) {
            return new Purchase(Scenarios.named(incident).customers().getFirst().id());
        }

        protected String storedEventsOf(String streamId) {
            return sql("select stream_position, message_type, message_data from messages where stream_id = '%s'"
                    .formatted(streamId));
        }

        protected void grafanaShows(String logQl, String text) {
            eventually(() -> assertThat(logs(logQl)).contains(text));
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-01")
    public static class InIncident01 extends OnAnIncident {
        @Test
        public void eachEvidenceOfMiasBrokenTraceIsReachable() {
            var mias = customersPurchase("incident-01");

            given(mias.waitingForThePayment())
                    .when(payOnTheCheckoutPage(mias.paymentId(), ScenarioSpecification.card))
                    .then(outcome -> {
                        eventually(() -> assertThat(
                                        traceIdsIn(traces("{ span.customerId = \"%s\" }".formatted(mias.customerId()))))
                                .hasSizeGreaterThan(2));
                        assertThat(topic("payments-responses", mias.paymentId().value()))
                                .contains("messageId", "baggage")
                                .doesNotContain("traceparent");
                        assertThat(storedEventsOf(mias.streams().get(2))).contains("PaymentAuthorized");
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-02")
    public static class InIncident02 extends OnAnIncident {
        @Test
        public void eachEvidenceOfNoahsTwoDeliveriesIsReachable() {
            var noahs = customersPurchase("incident-02");

            given(noahs.paid()).when(sendPackage(noahs.orderId())).then(outcome -> {
                eventually(() -> assertThat(traces("{ name = \"handle PaymentAuthorized\" && span.customerId = \"%s\" }"
                                .formatted(noahs.customerId())))
                        .contains("traceID"));
                assertThat(messageIdsIn(
                                topic("payments-responses", noahs.paymentId().value())))
                        .containsValue(2L);
                assertThat(sql("select count(*) as charges from messages where stream_id = '%s'"
                                        .formatted(noahs.streams().get(2))
                                + " and message_type like '%PaymentCaptured'"))
                        .contains("'charges': 1");
            });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-03")
    public static class InIncident03 extends OnAnIncident {
        @Test
        public void eachEvidenceOfTheStuckOrderStatusesIsReachable() {
            var olgas = customersPurchase("incident-03");

            given(olgas.waitingForThePayment())
                    .when(payOnTheCheckoutPage(olgas.paymentId(), ScenarioSpecification.card))
                    .then(expectFailed("order-statuses"), outcome -> {
                        eventually(() -> assertThat(prometheus(
                                        "max by (eventdriven_subscription_name) (eventdriven_subscription_failed)"))
                                .contains("order-statuses"));
                        grafanaShows(
                                "{service_name=\"e-commerce\"} |= \"order-statuses\"",
                                "Subscription 'order-statuses' failed");
                        eventually(() -> assertThat(sql("""
                                        select m.stream_id, m.message_type
                                        from messages m join processor_checkpoints c on c.processor_id = 'order-statuses'
                                        where (m.transaction_id, m.global_position)
                                              > (c.last_processed_transaction_id::text::xid8, c.last_processed_position)
                                        order by m.transaction_id, m.global_position
                                        limit 1
                                        """)).contains(streamName(olgas), "OrderConfirmed"));
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-04")
    public static class InIncident04 extends OnAnIncident {
        @Test
        public void eachEvidenceOfPiasSlowViewIsReachable() {
            var pias = customersPurchase("incident-04");

            given(ScenarioSpecification.waitingOnlyFor(pias.checkedOut()))
                    .when(attempt(getOrderStatus(pias.customerId(), pias.orderId())))
                    .then(outcome -> {
                        assertThat(storedEventsOf(streamName(pias))).contains("OrderPlaced");
                        eventually(() -> assertThat(
                                        prometheus(
                                                "max by (eventdriven_subscription_name) (eventdriven_subscription_lag_max_milliseconds)"))
                                .contains("order-statuses"));
                    });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-05")
    public static class InIncident05 extends OnAnIncident {
        @Test
        public void eachEvidenceOfQuinnsRefusedCaptureIsReachable() {
            var quinns = customersPurchase("incident-05");

            given(quinns.paid()).when(sendPackage(quinns.orderId())).then(outcome -> {
                assertThat(storedEventsOf(quinns.streams().get(2))).contains("PaymentCaptureFailed");
                assertThat(storedEventsOf(quinns.streams().get(1))).contains("OrderPaymentFailed", "dueAt");
                Services.using(
                        "grafana",
                        client -> assertThat(call(client, "alerting_rules_read", Map.of("operation", "list")))
                                .contains("Capture failed"));
            });
        }
    }

    @TestPropertySource(properties = "workshop.scenario=incident-06")
    public static class InIncident06 extends OnAnIncident {
        @Test
        public void eachEvidenceOfLeasDatabaseErrorsIsReachable() {
            var leas = customersPurchase("incident-06");

            given(leas.paid()).when(sendPackage(leas.orderId())).then(outcome -> {
                grafanaShows("{service_name=\"e-commerce\"} |= \"it continues from its checkpoint\"", "Subscription '");
                eventually(() -> assertThat(prometheus("sum(ecommerce_order_revenue_dollars_sum)"))
                        .contains("value"));
                assertThat(sql("select processor_id, last_processed_position from processor_checkpoints"))
                        .contains("order-statuses");
                assertThat(sql("select count(*) as rows from order_status where order_id_value = '%s'"
                                .formatted(leas.orderId().value())))
                        .contains("'rows': 1");
            });
        }
    }
}
