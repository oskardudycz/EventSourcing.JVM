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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class WorkshopGradleTests {
    private final WorkshopPorts ports = WorkshopPorts.free();
    private final RunningWorkshop workshop = new RunningWorkshop(ports);
    private final String composeProject = "workshop-gradle-tests-" + UUID.randomUUID();
    private final Path log = Path.of("build", "workshop-tests", composeProject + ".log");

    @BeforeAll
    static void buildTheServiceImagesFromTheLocalCode() throws Exception {
        var log = Path.of("build", "workshop-tests", "images.log");
        Files.createDirectories(log.getParent());
        var build = new ProcessBuilder("docker", "compose", "--profile", "workshop-services", "build")
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        build.environment().put("ECOMMERCE_IMAGE_TAG", RunningWorkshop.LOCAL_IMAGE_TAG);
        var process = build.start();

        assertThat(process.waitFor(15, TimeUnit.MINUTES)).isTrue();
        assertThat(process.exitValue()).isZero();
    }

    @AfterAll
    static void removeTheLocalImages() {
        RunningWorkshop.removeLocalImages();
    }

    @Test
    public void theWorkshopRunsFromTheLocalCodeOnKafkaWithTheScenarioAndTheShopper() throws Exception {
        var gradle = gradlew("workshop", "-Pscenario=delivery-guarantees");
        try {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.kafbatUIUrl());

            assertThat(workshop.developerToolsPage())
                    .contains("delivery-guarantees", "The warehouse&#39;s stock check fails for Eva", "Switch off");
            await().atMost(Duration.ofMinutes(1))
                    .untilAsserted(() -> assertThat(Files.readString(Path.of("build", "workshop", "shopper.log")))
                            .contains(
                                    "The shopper starts shopping with the customers of scenario delivery-guarantees"));

            workshop.buysShoesAndWaitsForTheOrder();

            await().atMost(Duration.ofMinutes(1))
                    .untilAsserted(() ->
                            assertThat(workshop.kafkaTopics()).contains("payments-responses", "shipments-requests"));
            assertThat(workshop.runSavedQuery("stream-events").path("rows").size())
                    .isPositive();
        } finally {
            stop(gradle);
        }
    }

    @Test
    public void theWorkshopRunsFromTheLocalCodeOnRabbitMQWithoutAScenario() throws Exception {
        var gradle = gradlew("workshop", "-Pbus=rabbitmq");
        try {
            workshop.awaitAnswering(ports.shopUrl() + "/shop/login");
            workshop.awaitAnswering(ports.rabbitMQManagementUrl());

            workshop.buysShoesAndWaitsForTheOrder();

            assertThat(workshop.rabbitMQQueues()).contains("orders-payments-responses", "shipments-requests");
            assertThat(workshop.runSavedQuery("stream-events").path("rows").size())
                    .isPositive();
        } finally {
            stop(gradle);
        }
    }

    @Test
    public void anUnknownBusFailsNamingTheAllowedValues() throws Exception {
        var gradle = gradlew("workshop", "-Pbus=activemq");

        assertThat(gradle.waitFor(5, TimeUnit.MINUTES)).isTrue();
        assertThat(gradle.exitValue()).isNotZero();
        assertThat(output()).contains("The workshop doesn't run on bus 'activemq'. Allowed values: kafka, rabbitmq");
    }

    private Process gradlew(String... arguments) throws IOException {
        Files.createDirectories(log.getParent());
        var command = new ArrayList<>(List.of("./gradlew", "--no-daemon", "--console=plain"));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command)
                .directory(new File("."))
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().putAll(ports.environment());
        builder.environment()
                .putAll(Map.of(
                        "COMPOSE_PROJECT_NAME",
                        composeProject,
                        "ECOMMERCE_IMAGE_TAG",
                        RunningWorkshop.LOCAL_IMAGE_TAG));
        return builder.start();
    }

    private String output() throws IOException {
        return Files.readString(log, StandardCharsets.UTF_8);
    }

    private void stop(Process gradle) throws Exception {
        var processes = new ArrayList<>(gradle.descendants().toList());
        processes.add(gradle.toHandle());
        processes.forEach(ProcessHandle::destroy);
        for (var process : processes) process.onExit().get(1, TimeUnit.MINUTES);

        var down = new ProcessBuilder(
                        "docker",
                        "compose",
                        "--project-name",
                        composeProject,
                        "--profile",
                        "workshop-services",
                        "down",
                        "--volumes")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
                .start();
        assertThat(down.waitFor(2, TimeUnit.MINUTES)).isTrue();
    }
}
