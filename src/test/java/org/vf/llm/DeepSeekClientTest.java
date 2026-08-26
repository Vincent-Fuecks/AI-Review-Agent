package org.vf.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.vf.tools.Tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeepSeekClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Tool dummyTool(String name) {
        return new Tool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "dummy";
            }

            @Override
            public JsonNode parametersSchema() {
                return MAPPER.createObjectNode().put("type", "object");
            }

            @Override
            public JsonNode execute(JsonNode arguments) {
                return MAPPER.createObjectNode();
            }
        };
    }

    @Test
    void sendsOpenAiFormatAndParsesToolCalls() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();

        server.createContext("/chat/completions", exchange -> {
            byte[] request = exchange.getRequestBody().readAllBytes();
            capturedBody.set(new String(request, StandardCharsets.UTF_8));
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));

            String response = """
                    {"choices":[{"index":0,"message":{"role":"assistant","content":"",
                      "tool_calls":[{"id":"call_1","type":"function",
                        "function":{"name":"get_file","arguments":"{\\"path\\":\\"A.java\\"}"}}]},
                      "finish_reason":"tool_calls"}]}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            DeepSeekClient client = new DeepSeekClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "deepseek-v4-pro", "secret");

            List<ChatMessage> messages = List.of(
                    ChatMessage.system("sys"),
                    ChatMessage.user("hi"),
                    ChatMessage.toolResult("get_git_diff", "call_0", "{\"diff\":\"x\"}"));

            ChatResponse response = client.chat(messages, List.of(dummyTool("get_git_diff")));

            assertEquals(1, response.toolCalls().size());
            ToolCall call = response.toolCalls().get(0);
            assertEquals("call_1", call.id());
            assertEquals("get_file", call.name());
            assertEquals("A.java", call.arguments().get("path").asText());

            JsonNode sent = MAPPER.readTree(capturedBody.get());
            assertEquals("deepseek-v4-pro", sent.get("model").asText());
            JsonNode sentMessages = sent.get("messages");
            assertEquals("system", sentMessages.get(0).get("role").asText());
            assertEquals("tool", sentMessages.get(2).get("role").asText());
            assertEquals("call_0", sentMessages.get(2).get("tool_call_id").asText());
            assertEquals("get_git_diff", sent.get("tools").get(0).get("function").get("name").asText());
            assertEquals("Bearer secret", capturedAuth.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void parsesFinalContentWithoutToolCalls() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            String response = """
                    {"choices":[{"index":0,"message":{"role":"assistant",
                      "content":"{\\"findings\\":[]}"},"finish_reason":"stop"}]}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            DeepSeekClient client = new DeepSeekClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "deepseek-v4-pro", "secret");
            ChatResponse response = client.chat(List.of(ChatMessage.user("hi")), List.of());
            assertEquals("{\"findings\":[]}", response.content());
            assertTrue(response.toolCalls().isEmpty());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void non200StatusThrowsIOException() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            byte[] body = "{\"error\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            DeepSeekClient client = new DeepSeekClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "deepseek-v4-pro", "bad-key");
            assertThrows(java.io.IOException.class,
                    () -> client.chat(List.of(ChatMessage.user("hi")), List.of()));
        } finally {
            server.stop(0);
        }
    }
}
