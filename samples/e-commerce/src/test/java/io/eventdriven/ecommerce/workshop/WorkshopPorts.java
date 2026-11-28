package io.eventdriven.ecommerce.workshop;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.Map;
import org.testcontainers.DockerClientFactory;

record WorkshopPorts(
        int shop,
        int grafana,
        int otlpGrpc,
        int otlpHttp,
        int postgres,
        int kafka,
        int rabbitMQ,
        int rabbitMQManagement,
        int kafbatUI,
        int pgweb,
        int eventCatalog,
        int grafanaMcp,
        int postgresMcp,
        int postgresMcpBridge,
        int kafbatMcpBridge,
        int rabbitMQMcp) {

    static WorkshopPorts free() {
        return new WorkshopPorts(
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort(),
                freePort());
    }

    Map<String, String> environment() {
        return Map.ofEntries(
                Map.entry("SHOP_PORT", String.valueOf(shop)),
                Map.entry("GRAFANA_PORT", String.valueOf(grafana)),
                Map.entry("OTEL_GRPC_PORT", String.valueOf(otlpGrpc)),
                Map.entry("OTEL_HTTP_PORT", String.valueOf(otlpHttp)),
                Map.entry("POSTGRES_PORT", String.valueOf(postgres)),
                Map.entry("KAFKA_PORT", String.valueOf(kafka)),
                Map.entry("RABBITMQ_PORT", String.valueOf(rabbitMQ)),
                Map.entry("RABBITMQ_MANAGEMENT_PORT", String.valueOf(rabbitMQManagement)),
                Map.entry("KAFBAT_UI_PORT", String.valueOf(kafbatUI)),
                Map.entry("PGWEB_PORT", String.valueOf(pgweb)),
                Map.entry("EVENTCATALOG_PORT", String.valueOf(eventCatalog)),
                Map.entry("GRAFANA_MCP_PORT", String.valueOf(grafanaMcp)),
                Map.entry("POSTGRES_MCP_PORT", String.valueOf(postgresMcp)),
                Map.entry("POSTGRES_MCP_BRIDGE_PORT", String.valueOf(postgresMcpBridge)),
                Map.entry("KAFBAT_MCP_BRIDGE_PORT", String.valueOf(kafbatMcpBridge)),
                Map.entry("RABBITMQ_MCP_PORT", String.valueOf(rabbitMQMcp)));
    }

    Map<Integer, Integer> byShippedPort() {
        return Map.of(
                8091, grafanaMcp,
                8092, postgresMcp,
                8093, postgresMcpBridge,
                8090, kafbatUI,
                8094, kafbatMcpBridge,
                8095, rabbitMQMcp);
    }

    String shopUrl() {
        return url(shop);
    }

    String grafanaUrl() {
        return url(grafana);
    }

    String kafbatUIUrl() {
        return url(kafbatUI);
    }

    String rabbitMQManagementUrl() {
        return url(rabbitMQManagement);
    }

    String pgwebUrl() {
        return url(pgweb);
    }

    String eventCatalogUrl() {
        return url(eventCatalog);
    }

    String host() {
        return DockerClientFactory.instance().dockerHostIpAddress();
    }

    private String url(int port) {
        return "http://%s:%d".formatted(host(), port);
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
