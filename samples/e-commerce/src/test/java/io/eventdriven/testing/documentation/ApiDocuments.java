package io.eventdriven.testing.documentation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ApiDocuments {
    private ApiDocuments() {}

    public static JsonNode asyncApiOf(MockMvc mvc, String group) throws Exception {
        return documentAt(mvc, "/springwolf/docs/" + group);
    }

    public static Set<String> operationIdsOf(JsonNode document) {
        return new TreeSet<>(document.get("operations").propertyNames());
    }

    public static Map<String, Set<String>> channelsOf(JsonNode document) {
        var channels = new TreeMap<String, Set<String>>();

        for (var channel : document.get("channels").properties()) {
            var messages = new TreeSet<String>();
            for (var message : channel.getValue().get("messages").properties()) {
                var ref = message.getValue().get("$ref").asString();
                var component = document.get("components").get("messages").get(ref.substring(ref.lastIndexOf('/') + 1));
                messages.add(component.get("title").asString());
            }
            channels.put(channel.getValue().get("address").asString(), messages);
        }

        return channels;
    }

    public static String channelDescriptionOf(JsonNode document, String address) {
        for (var channel : document.get("channels").values())
            if (channel.get("address").asString().equals(address))
                return channel.path("description").asString("");
        throw new AssertionError("No channel " + address);
    }

    public static Map<String, Set<String>> actionsOf(JsonNode document) {
        var actions = new TreeMap<String, Set<String>>();

        for (var operation : document.get("operations").properties()) {
            var ref = operation.getValue().get("channel").get("$ref").asString();
            var channel = document.get("channels").get(ref.substring(ref.lastIndexOf('/') + 1));
            actions.computeIfAbsent(channel.get("address").asString(), ignored -> new TreeSet<>())
                    .add(operation.getValue().get("action").asString());
        }

        return actions;
    }

    public static String typeOf(JsonNode messages, String title) {
        for (var message : messages.properties())
            if (message.getValue().get("title").asString().equals(title))
                return message.getValue().get("x-eventcatalog-message-type").asString();
        throw new AssertionError("No message " + title);
    }

    private static JsonNode documentAt(MockMvc mvc, String url) throws Exception {
        var json = mvc.perform(get(url))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonMapper.builder().build().readTree(json);
    }
}
