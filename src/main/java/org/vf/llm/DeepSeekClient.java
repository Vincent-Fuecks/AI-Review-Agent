package org.vf.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.vf.tools.Tool;

/**
 * Client for an OpenAI-compatible /chat/completions endpoint,
 * used to run the review agent with the DeepSeek models.
 */
public final class DeepSeekClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final double temperature;
    private final HttpClient http;

    public DeepSeekClient(String baseUrl, String model, String apiKey) {
        this(baseUrl, model, apiKey, 0.0);
    }

    public DeepSeekClient(String baseUrl, String model, String apiKey, double temperature) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.apiKey = apiKey;
        this.temperature = temperature;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public ChatResponse chat(List<ChatMessage> messages, List<Tool> tools)
            throws IOException, InterruptedException {

        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", model);
        body.put("stream", false);

        ArrayNode messagesNode = body.putArray("messages");
        for (ChatMessage message : messages) {
            ObjectNode node = messagesNode.addObject();
            node.put("role", message.role());
            switch (message.role()) {
                case "tool" -> {
                    node.put("tool_call_id", message.toolCallId() == null ? "" : message.toolCallId());
                    node.put("content", message.content() == null ? "" : message.content());
                }
                case "assistant" -> {
                    if (message.content() != null && !message.content().isEmpty()) {
                        node.put("content", message.content());
                    }
                    if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
                        ArrayNode calls = node.putArray("tool_calls");
                        for (ToolCall call : message.toolCalls()) {
                            ObjectNode callNode = calls.addObject();
                            if (call.id() != null) {
                                callNode.put("id", call.id());
                            }
                            callNode.put("type", "function");
                            ObjectNode function = callNode.putObject("function");
                            function.put("name", call.name());
                            function.put("arguments", call.arguments() == null
                                    ? "{}" : call.arguments().toString());
                        }
                    }
                }
                default -> node.put("content", message.content() == null ? "" : message.content());
            }
        }

        if (tools != null && !tools.isEmpty()) {
            ArrayNode toolsNode = body.putArray("tools");
            for (Tool tool : tools) {
                ObjectNode toolNode = toolsNode.addObject();
                toolNode.put("type", "function");
                ObjectNode function = toolNode.putObject("function");
                function.put("name", tool.name());
                function.put("description", tool.description());
                function.set("parameters", tool.parametersSchema());
            }
        }
        body.put("temperature", temperature);

        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("DeepSeek API is not reachable at " + baseUrl
                    + ": " + e.getMessage(), e);
        }

        if (response.statusCode() != 200) {
            throw new IOException("DeepSeek API error (status " + response.statusCode()
                    + "): " + response.body());
        }

        return parseResponse(MAPPER.readTree(response.body()));
    }

    private static ChatResponse parseResponse(JsonNode root) {
        JsonNode choice = root.path("choices").path(0);
        JsonNode message = choice.get("message");

        String content = "";
        if (message != null && message.has("content") && message.get("content").isTextual()) {
            content = message.get("content").asText();
        }

        List<ToolCall> toolCalls = new ArrayList<>();
        JsonNode callsNode = message == null ? null : message.get("tool_calls");
        if (callsNode != null && callsNode.isArray()) {
            for (JsonNode call : callsNode) {
                JsonNode function = call.get("function");
                if (function == null) {
                    continue;
                }
                String id = call.path("id").asText(null);
                String name = function.path("name").asText("");
                toolCalls.add(new ToolCall(id, name, parseArguments(function.get("arguments"))));
            }
        }

        String doneReason = choice.path("finish_reason").asText(null);
        return new ChatResponse(content, toolCalls, doneReason);
    }

    private static JsonNode parseArguments(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return MAPPER.createObjectNode();
        }
        if (node.isObject()) {
            return node;
        }
        if (node.isTextual()) {
            String text = node.asText();
            if (text.isBlank()) {
                return MAPPER.createObjectNode();
            }
            try {
                return MAPPER.readTree(text);
            } catch (IOException e) {
                return MAPPER.createObjectNode();
            }
        }
        return MAPPER.createObjectNode();
    }
}
