package io.eventdriven.ecommerce.workshop.shopper;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public class ShopClient {
    public record Answer(int status, Optional<String> location, Optional<String> eTag, String body) {}

    private static final Duration timeout = Duration.ofSeconds(15);

    private final URI shop;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private volatile Instant lastAnswerAt = Instant.MIN;

    public ShopClient(URI shop) {
        this.shop = shop;
    }

    public Answer get(String path) {
        return send(request(path).GET());
    }

    public Answer postForm(String path, Map<String, String> form) {
        return send(request(path)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form.entrySet().stream()
                        .map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), UTF_8))
                        .collect(Collectors.joining("&")))));
    }

    public Answer postJson(String path, String json) {
        return send(request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    public Answer post(String path, Map<String, String> headers) {
        var request = request(path).POST(HttpRequest.BodyPublishers.noBody());
        headers.forEach(request::header);

        return send(request);
    }

    public boolean answeredSince(Instant moment) {
        return !lastAnswerAt.isBefore(moment);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(shop.resolve(path)).timeout(timeout);
    }

    private Answer send(HttpRequest.Builder request) {
        try {
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            lastAnswerAt = Instant.now();

            return new Answer(
                    response.statusCode(),
                    response.headers().firstValue("Location"),
                    response.headers().firstValue("ETag"),
                    response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The call to the shop was interrupted", e);
        }
    }
}
