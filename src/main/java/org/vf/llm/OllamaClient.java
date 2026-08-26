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
 * Client for the Ollama native /api/chat endpoint (AC02, AC05).
 * Uses the JDK HttpClient; no additional HTTP library is required.
 */
public final class OllamaClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String model;
    private final double temperature;
    private final HttpClient http;

    public OllamaClient(String baseUrl, String model) {
        this(baseUrl, model, 0.0);
    }

    public OllamaClient(String baseUrl, String model, double temperature) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.temperature = temperature;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Checks that the Ollama service is reachable (AC02).
     */
    public void ping() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("Ollama responded with status " + response.statusCode());
            }
        } catch (IOException e) {
            throw new IOException("Ollama is not reachable at " + baseUrl
                    + ". Is the Ollama service running?", e);
        }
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
            if (message.content() != null && !message.content().isEmpty()) {
                node.put("content", message.content());
            }
            if (message.toolName() != null) {
                node.put("tool_name", message.toolName());
            }
            if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
                ArrayNode calls = node.putArray("tool_calls");
                for (ToolCall call : message.toolCalls()) {
                    ObjectNode callNode = calls.addObject();
                    ObjectNode function = callNode.putObject("function");
                    function.put("name", call.name());
                    function.set("arguments",
                            call.arguments() == null ? MAPPER.createObjectNode() : call.arguments());
                }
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

        ObjectNode options = body.putObject("options");
        options.put("temperature", temperature);

        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("Ollama is not reachable at " + baseUrl
                    + ". Is the Ollama service running?", e);
        }

        if (response.statusCode() != 200) {
            throw new IOException("Ollama API error (status " + response.statusCode()
                    + "): " + response.body());
        }

        return parseResponse(MAPPER.readTree(response.body()));
    }

    private static ChatResponse parseResponse(JsonNode root) {
        JsonNode message = root.get("message");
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
                String name = function.path("name").asText("");
                String id = call.path("id").asText(null);
                toolCalls.add(new ToolCall(id, name, parseArguments(function.get("arguments"))));
            }
        }

        String doneReason = root.path("done_reason").asText(null);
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
