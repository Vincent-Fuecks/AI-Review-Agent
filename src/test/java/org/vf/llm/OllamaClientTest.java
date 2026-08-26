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

class OllamaClientTest {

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
    void sendsOllamaFormatAndParsesToolCalls() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> capturedBody = new AtomicReference<>();

        server.createContext("/api/chat", exchange -> {
            byte[] request = exchange.getRequestBody().readAllBytes();
            capturedBody.set(new String(request, StandardCharsets.UTF_8));

            String response = """
                    {"model":"qwen3:1.7b-q4_K_M",
                     "message":{"role":"assistant","content":"",
                       "tool_calls":[{"function":{"name":"get_file",
                         "arguments":{"path":"A.java"}}}]},
                     "done_reason":"tool_calls"}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "qwen3:1.7b-q4_K_M");

            List<ChatMessage> messages = List.of(
                    ChatMessage.system("sys"),
                    ChatMessage.user("hi"),
                    ChatMessage.toolResult("get_git_diff", "call_0", "{\"diff\":\"x\"}"));

            ChatResponse response = client.chat(messages, List.of(dummyTool("get_git_diff")));

            assertEquals(1, response.toolCalls().size());
            ToolCall call = response.toolCalls().get(0);
            assertEquals("get_file", call.name());
            assertEquals("A.java", call.arguments().get("path").asText());

            JsonNode sent = MAPPER.readTree(capturedBody.get());
            assertEquals("qwen3:1.7b-q4_K_M", sent.get("model").asText());
            JsonNode sentMessages = sent.get("messages");
            assertEquals("tool", sentMessages.get(2).get("role").asText());
            assertEquals("get_git_diff", sentMessages.get(2).get("tool_name").asText());
            assertEquals("get_git_diff", sent.get("tools").get(0).get("function").get("name").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pingSucceedsWhenOllamaResponds200() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            byte[] body = "{\"models\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "m");
            client.ping();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pingFailsWhenOllamaRespondsError() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            byte[] body = "oops".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "m");
            assertThrows(java.io.IOException.class, client::ping);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void non200ChatStatusThrowsIOException() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] body = "{\"error\":\"bad\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "m");
            assertThrows(java.io.IOException.class,
                    () -> client.chat(List.of(ChatMessage.user("hi")), List.of()));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void parsesFinalContentWithoutToolCalls() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            String response = """
                    {"model":"m","message":{"role":"assistant",
                      "content":"{\\"findings\\":[]}"},"done_reason":"stop"}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OllamaClient client = new OllamaClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "m");
            ChatResponse response = client.chat(List.of(ChatMessage.user("hi")), List.of());
            assertEquals("{\"findings\":[]}", response.content());
            assertTrue(response.toolCalls().isEmpty());
        } finally {
            server.stop(0);
        }
    }
}
