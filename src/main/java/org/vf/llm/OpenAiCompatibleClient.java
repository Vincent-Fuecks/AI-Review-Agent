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
 * Client for an OpenAI-compatible /v1/chat/completions endpoint with an
 * optional Bearer API key. Used for the company-internal Ollama endpoint
 * (kind = "openai", US-003 Q3).
 */
public final class OpenAiCompatibleClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String endpoint;
    private final String model;
    private final String apiKey;
    private final double temperature;
    private final HttpClient http;

    public OpenAiCompatibleClient(String baseUrl, String model, String apiKey, double temperature) {
        this.endpoint = buildEndpoint(baseUrl);
        this.model = model;
        this.apiKey = apiKey;
        this.temperature = temperature;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    private static String buildEndpoint(String baseUrl) {
        String normalized = baseUrl.replaceAll("/+$", "");
        if (normalized.endsWith("/v1")) {
            return normalized + "/chat/completions";
        }
        return normalized + "/v1/chat/completions";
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

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (apiKey != null && !apiKey.isBlank()) {
            requestBuilder.header("Authorization", "Bearer " + apiKey);
        }
        HttpRequest request = requestBuilder.build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("Model endpoint is not reachable at " + endpoint
                    + ": " + e.getMessage(), e);
        }

        if (response.statusCode() != 200) {
            throw new IOException("Model API error (status " + response.statusCode()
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
