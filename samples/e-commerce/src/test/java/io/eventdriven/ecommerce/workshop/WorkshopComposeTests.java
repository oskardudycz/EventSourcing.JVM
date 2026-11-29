package io.eventdriven.ecommerce.workshop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.ComposeContainer;
import tools.jackson.databind.json.JsonMapper;

public class WorkshopComposeTests {
    private static final File COMPOSE_FILE = new File("docker-compose.yml");

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class OnKafka {
        private final WorkshopPorts ports = WorkshopPorts.free();
        private final RunningWorkshop workshop = new RunningWorkshop(ports);
        private ComposeContainer compose;

        @BeforeAll
        void startTheWorkshopFromTheLocalImage() {
            compose = workshopOn(ports, Map.of("WORKSHOP_SCENARIO", "delivery-guarantees"));
            compose.start();
        }

        @Test
        public void theScenarioSetWhenStartingRunsWithItsFaultsOnAndTheShopperShopsInIt() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");

            assertThat(workshop.developerToolsPage())
                    .contains("delivery-guarantees", "The warehouse&#39;s stock check fails for Eva", "Switch off");
            await().atMost(Duration.ofMinutes(2))
                    .untilAsserted(() -> assertThat(compose.getContainerByServiceName("shopper-1")
                                    .orElseThrow()
                                    .getLogs())
                            .contains(
                                    "The shopper starts shopping with the customers of scenario delivery-guarantees"));
        }

        @AfterAll
        void stopTheWorkshop() {
            compose.stop();
        }

        @Test
        public void theShopAndEveryBrowserToolAnswer() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.grafanaUrl());
            workshop.awaitAnswering(ports.eventCatalogUrl());
            workshop.awaitAnswering(ports.eventCatalogUrl() + "/architecture");
            workshop.awaitAnswering(ports.kafbatUIUrl());
            workshop.awaitAnswering(ports.pgwebUrl());
        }

        @Test
        public void aPurchaseGoesThroughKafka() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.kafbatUIUrl());

            workshop.buysShoesAndWaitsForTheOrder();

            await().atMost(Duration.ofMinutes(1))
                    .untilAsserted(() ->
                            assertThat(workshop.kafkaTopics()).contains("payments-responses", "shipments-requests"));
        }

        @Test
        public void thePostgreSQLUISavedQueriesShowAPurchaseAndCannotWrite() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.pgwebUrl());
            workshop.buysShoesAndWaitsForTheOrder();

            assertThat(workshop.savedQueries())
                    .containsExactlyInAnyOrder(
                            "stream-events", "correlation-events", "subscription-checkpoints", "order-views");
            for (var query : workshop.savedQueries()) {
                assertThat(workshop.runSavedQuery(query).path("rows").size())
                        .as("rows of the saved query %s", query)
                        .isPositive();
            }
            assertThat(workshop.runQuery("create table attendee_notes(note text)")
                            .path("error")
                            .asString())
                    .contains("not allowed in read-only mode");
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class OnRabbitMQ {
        private final WorkshopPorts ports = WorkshopPorts.free();
        private final RunningWorkshop workshop = new RunningWorkshop(ports);
        private ComposeContainer compose;

        @BeforeAll
        void startTheWorkshopWithRabbitMQ() {
            compose = workshopOn(ports, Map.of("MESSAGING_BUS", "rabbitmq"));
            compose.start();
        }

        @AfterAll
        void stopTheWorkshop() {
            compose.stop();
        }

        @Test
        public void aPurchaseGoesThroughRabbitMQAndItsManagementUIShowsTheQueues() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.rabbitMQManagementUrl());

            workshop.buysShoesAndWaitsForTheOrder();

            assertThat(workshop.rabbitMQQueues()).contains("orders-payments-responses", "shipments-requests");
        }

        @Test
        public void theShopAndEveryBrowserToolAnswerWithBothBrokerUIs() {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.grafanaUrl());
            workshop.awaitAnswering(ports.eventCatalogUrl());
            workshop.awaitAnswering(ports.kafbatUIUrl());
            workshop.awaitAnswering(ports.rabbitMQManagementUrl());
            workshop.awaitAnswering(ports.pgwebUrl());
        }
    }

    @Test
    public void theTagSetInTheEnvFileIsTheImageTheWorkshopPulls(@TempDir Path folder) throws Exception {
        var envFile = folder.resolve(".env");
        Files.writeString(
                envFile,
                Files.readString(Path.of(".env")).replace("ECOMMERCE_IMAGE_TAG=latest", "ECOMMERCE_IMAGE_TAG=0123abc"));

        var services = JsonMapper.builder()
                .build()
                .readTree(dockerCompose(
                        "--env-file", envFile.toString(), "--profile", "workshop", "config", "--format", "json"))
                .path("services");

        assertThat(services.path("ecommerce").path("image").asString()).isEqualTo(RunningWorkshop.IMAGE + ":0123abc");
        assertThat(services.path("eventcatalog").path("image").asString())
                .isEqualTo(RunningWorkshop.EVENTCATALOG_IMAGE + ":0123abc");
    }

    @Test
    public void theScenarioSetWhenStartingReachesTheApplication() throws Exception {
        var environment = JsonMapper.builder()
                .build()
                .readTree(dockerComposeWith(
                        Map.of("WORKSHOP_SCENARIO", "tools"), "--profile", "workshop", "config", "--format", "json"))
                .path("services")
                .path("ecommerce")
                .path("environment");

        assertThat(environment.path("WORKSHOP_SCENARIO").asString()).isEqualTo("tools");
    }

    @Test
    public void theScenarioSetWhenStartingReachesTheShopper() throws Exception {
        var environment = JsonMapper.builder()
                .build()
                .readTree(dockerComposeWith(
                        Map.of("WORKSHOP_SCENARIO", "tools"), "--profile", "workshop", "config", "--format", "json"))
                .path("services")
                .path("shopper")
                .path("environment");

        assertThat(environment.path("WORKSHOP_SCENARIO").asString()).isEqualTo("tools");
        assertThat(environment.path("SHOP_URL").asString()).isEqualTo("http://ecommerce:8080");
    }

    @Test
    public void withoutAScenarioTheApplicationGetsNoScenarioSetting() throws Exception {
        var environment = JsonMapper.builder()
                .build()
                .readTree(dockerCompose("--profile", "workshop", "config", "--format", "json"))
                .path("services")
                .path("ecommerce")
                .path("environment");

        assertThat(environment.path("WORKSHOP_SCENARIO").isNull()).isTrue();
    }

    @Test
    public void bothWorkshopProfilesStartTheMcpServersForAgents() throws Exception {
        for (var profile : List.of("workshop", "workshop-services")) {
            var services = JsonMapper.builder()
                    .build()
                    .readTree(dockerCompose("--profile", profile, "config", "--format", "json"))
                    .path("services");

            assertThat(services.propertyNames())
                    .as("services of the profile %s", profile)
                    .contains(
                            "grafana-mcp",
                            "postgres-agent-role",
                            "postgres-mcp",
                            "postgres-mcp-bridge",
                            "kafbat-mcp-bridge",
                            "rabbitmq-mcp");
            assertThat(services.path("kafbat-ui")
                            .path("environment")
                            .path("MCP_ENABLED")
                            .asString())
                    .isEqualTo("true");
        }
    }

    @Test
    public void theRabbitMQMcpServerRunsInAPublishedImageWithThePackagesReleasedByAFixedDate() throws Exception {
        var rabbitMQMcp = JsonMapper.builder()
                .build()
                .readTree(dockerCompose("--profile", "workshop", "config", "--format", "json"))
                .path("services")
                .path("rabbitmq-mcp");

        assertThat(rabbitMQMcp.has("build")).isFalse();
        assertThat(rabbitMQMcp.path("image").asString()).isEqualTo("supercorp/supergateway:4.2.4-uvx");
        assertThat(rabbitMQMcp.path("command").get(1).asString())
                .isEqualTo("uvx --exclude-newer 2026-11-28 amq-mcp-server-rabbitmq==4.0.0");
    }

    @Test
    public void withoutAFixedTagTheWorkshopPullsTheLatestImage() throws Exception {
        var services = JsonMapper.builder()
                .build()
                .readTree(dockerCompose("--profile", "workshop", "config", "--format", "json"))
                .path("services");

        assertThat(services.path("ecommerce").path("image").asString()).isEqualTo(RunningWorkshop.IMAGE + ":latest");
    }

    private static ComposeContainer workshopOn(WorkshopPorts ports, Map<String, String> settings) {
        var environment = new HashMap<>(ports.environment());
        environment.putAll(settings);
        environment.put("COMPOSE_PROFILES", "workshop");
        environment.put("ECOMMERCE_IMAGE_TAG", RunningWorkshop.LOCAL_IMAGE_TAG);

        return new ComposeContainer(COMPOSE_FILE)
                .withEnv(environment)
                .withBuild(true)
                .withPull(false)
                .withRemoveVolumes(true);
    }

    @AfterAll
    static void removeTheLocalImages() {
        RunningWorkshop.removeLocalImages();
    }

    private static String dockerCompose(String... arguments) throws IOException, InterruptedException {
        return dockerComposeWith(Map.of(), arguments);
    }

    private static String dockerComposeWith(Map<String, String> environment, String... arguments)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("docker", "compose", "--file", COMPOSE_FILE.getPath()));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command);
        builder.environment().remove("WORKSHOP_SCENARIO");
        builder.environment().putAll(environment);
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        var errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor(1, TimeUnit.MINUTES)).isTrue();
        assertThat(process.exitValue()).as(errors).isZero();
        return output;
    }
}
