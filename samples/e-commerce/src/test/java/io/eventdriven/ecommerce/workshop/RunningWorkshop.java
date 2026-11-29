package io.eventdriven.ecommerce.workshop;

import static io.eventdriven.ecommerce.orders.OrderRequests.getOrderStatus;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.addProductItem;
import static io.eventdriven.ecommerce.shoppingcarts.ShoppingCartRequests.checkOut;
import static io.eventdriven.testing.api.ApiE2ESpecification.weakETag;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.eventdriven.ecommerce.orders.Order;
import io.eventdriven.ecommerce.shoppingcarts.ShoppingCart;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQConnection;
import io.eventdriven.testing.messaging.rabbitmq.RabbitMQManagement;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.DockerClientFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class RunningWorkshop {
    static final String IMAGE = "ghcr.io/oskardudycz/eventsourcing.jvm/e-commerce";
    static final String EVENTCATALOG_IMAGE = "ghcr.io/oskardudycz/eventsourcing.jvm/e-commerce-eventcatalog";
    static final String RABBITMQ_MCP_IMAGE = "ghcr.io/oskardudycz/eventsourcing.jvm/e-commerce-rabbitmq-mcp";
    static final String LOCAL_IMAGE_TAG = "workshop-tests";
    private static final Duration STARTUP = Duration.ofMinutes(5);
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final WorkshopPorts ports;

    RunningWorkshop(WorkshopPorts ports) {
        this.ports = ports;
    }

    void awaitAnswering(String url) {
        await().atMost(STARTUP)
                .pollInterval(Duration.ofMillis(50))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(get(url).statusCode())
                        .as("status of %s", url)
                        .isEqualTo(200));
    }

    Order.Id buysShoesAndWaitsForTheOrder() {
        var shop = RestTestClient.bindToServer().baseUrl(ports.shopUrl()).build();
        var customerId = UUID.randomUUID();
        var orderId = Order.Id.derivedFrom(ShoppingCart.Id.of(customerId, 1).value());

        addProductItem(customerId, UUID.randomUUID(), 2)
                .apply(shop)
                .exchange()
                .expectStatus()
                .is2xxSuccessful();
        checkOut(customerId, weakETag(0)).apply(shop).exchange().expectStatus().isEqualTo(HttpStatus.ACCEPTED);

        await().atMost(Duration.ofMinutes(1))
                .untilAsserted(() -> getOrderStatus(customerId, orderId)
                        .apply(shop)
                        .exchange()
                        .expectStatus()
                        .isOk());

        return orderId;
    }

    String developerToolsPage() {
        return get(ports.shopUrl() + "/developer-tools").body();
    }

    List<String> kafkaTopics() {
        return names(getJson(ports.kafbatUIUrl() + "/api/clusters/e-commerce/topics?perPage=100")
                .path("topics"));
    }

    List<String> rabbitMQQueues() {
        return new RabbitMQManagement(new RabbitMQConnection(
                        ports.host(), ports.rabbitMQ(), ports.rabbitMQManagement(), "guest", "guest"))
                .queueNames();
    }

    List<String> savedQueries() {
        return getJson(ports.pgwebUrl() + "/api/local_queries")
                .valueStream()
                .map(query -> query.path("id").asString())
                .toList();
    }

    JsonNode runSavedQuery(String id) {
        return postJson(ports.pgwebUrl() + "/api/local_queries/" + id, "");
    }

    JsonNode runQuery(String sql) {
        return postJson(ports.pgwebUrl() + "/api/query", "query=" + URLEncoder.encode(sql, StandardCharsets.UTF_8));
    }

    static void removeLocalImages() {
        var docker = DockerClientFactory.instance().client();
        for (var image : List.of(
                IMAGE + ":" + LOCAL_IMAGE_TAG,
                EVENTCATALOG_IMAGE + ":" + LOCAL_IMAGE_TAG,
                RABBITMQ_MCP_IMAGE + ":" + LOCAL_IMAGE_TAG)) {
            if (!docker.listImagesCmd().withReferenceFilter(image).exec().isEmpty())
                docker.removeImageCmd(image).exec();
        }
    }

    private static List<String> names(JsonNode items) {
        var names = new ArrayList<String>();
        items.forEach(item -> names.add(item.path("name").asString()));
        return names;
    }

    private static JsonNode getJson(String url) {
        return json.readTree(get(url).body());
    }

    private static JsonNode postJson(String url, String form) {
        return json.readTree(send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build())
                .body());
    }

    private static HttpResponse<String> get(String url) {
        return send(HttpRequest.newBuilder(URI.create(url)).build());
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("Calling %s failed".formatted(request.uri()), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Calling %s was interrupted".formatted(request.uri()), e);
        }
    }
}
