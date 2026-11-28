package io.eventdriven.ecommerce.workshop;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.ProtocolVersions;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.toml.TomlMapper;

final class AgentConfigs {
    enum Transport {
        Sse,
        StreamableHttp
    }

    record Server(String name, Transport transport, URI url) {}

    enum Agent {
        ClaudeCode(".mcp.json"),
        Codex(".codex/config.toml"),
        OpenCode("opencode.json");

        final String configFile;

        Agent(String configFile) {
            this.configFile = configFile;
        }
    }

    private static final List<String> protocolVersionsTheAgentsSpeak = List.of(
            ProtocolVersions.MCP_2025_11_25,
            ProtocolVersions.MCP_2025_06_18,
            ProtocolVersions.MCP_2025_03_26,
            ProtocolVersions.MCP_2024_11_05);

    private AgentConfigs() {}

    static Map<String, Server> serversOf(Agent agent) {
        var file = Path.of(agent.configFile).toFile();

        return switch (agent) {
            case ClaudeCode ->
                serversIn(
                        JsonMapper.builder().build().readTree(file).path("mcpServers"),
                        server -> switch (server.path("type").asString()) {
                            case "sse" -> Transport.Sse;
                            case "http" -> Transport.StreamableHttp;
                            default -> throw new IllegalStateException("Unknown transport in " + server);
                        });
            case Codex ->
                serversIn(
                        TomlMapper.builder().build().readTree(file).path("mcp_servers"),
                        server -> Transport.StreamableHttp);
            case OpenCode ->
                serversIn(
                        JsonMapper.builder().build().readTree(file).path("mcp").path("servers"),
                        server -> Transport.StreamableHttp);
        };
    }

    static McpSyncClient connect(Server server, WorkshopPorts ports) {
        var port = ports.byShippedPort().get(server.url().getPort());
        if (port == null) throw new IllegalStateException("No workshop port for " + server);

        var base = "http://%s:%d".formatted(ports.host(), port);
        var transport = switch (server.transport()) {
            case Sse ->
                HttpClientSseClientTransport.builder(base)
                        .sseEndpoint(server.url().getPath())
                        .build();
            case StreamableHttp ->
                HttpClientStreamableHttpTransport.builder(base)
                        .endpoint(server.url().getPath())
                        .supportedProtocolVersions(protocolVersionsTheAgentsSpeak)
                        .build();
        };
        var client = McpClient.sync(transport)
                .clientInfo(new McpSchema.Implementation("workshop-tests", "1.0.0"))
                .requestTimeout(Duration.ofMinutes(1))
                .initializationTimeout(Duration.ofSeconds(20))
                .build();
        client.initialize();

        return client;
    }

    static String call(McpSyncClient client, String tool, Map<String, Object> arguments) {
        var result = client.callTool(new McpSchema.CallToolRequest(tool, arguments));

        return result.content().stream()
                .flatMap(content ->
                        content instanceof McpSchema.TextContent text ? Stream.of(text.text()) : Stream.empty())
                .collect(Collectors.joining("\n"));
    }

    static boolean isError(McpSyncClient client, String tool, Map<String, Object> arguments) {
        return Boolean.TRUE.equals(
                client.callTool(new McpSchema.CallToolRequest(tool, arguments)).isError());
    }

    private static Map<String, Server> serversIn(JsonNode servers, Function<JsonNode, Transport> transportOf) {
        var found = new TreeMap<String, Server>();
        servers.properties()
                .forEach(server -> found.put(
                        server.getKey(),
                        new Server(
                                server.getKey(),
                                transportOf.apply(server.getValue()),
                                URI.create(server.getValue().path("url").asString()))));
        return found;
    }
}
