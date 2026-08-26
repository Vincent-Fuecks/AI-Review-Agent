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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleClientTest {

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
    void usesV1ChatCompletionsEndpointAndSendsBearerKey() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();

        server.createContext("/v1/chat/completions", exchange -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String response = """
                    {"choices":[{"index":0,"message":{"role":"assistant","content":"",
                      "tool_calls":[{"id":"call_1","type":"function",
                        "function":{"name":"get_file","arguments":"{\\"path\\":\\"A.java\\"}"}}]},
                      "finish_reason":"tool_calls"}]}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "company-model", "sk-secret", 0.0);

            ChatResponse response = client.chat(
                    List.of(ChatMessage.user("hi")), List.of(dummyTool("get_git_diff")));

            assertEquals("/v1/chat/completions", capturedPath.get());
            assertEquals("Bearer sk-secret", capturedAuth.get());
            assertEquals(1, response.toolCalls().size());
            assertEquals("get_file", response.toolCalls().get(0).name());
            assertEquals("A.java", response.toolCalls().get(0).arguments().get("path").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void omitsAuthHeaderWithoutKey() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        server.createContext("/v1/chat/completions", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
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
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "local-model", null, 0.0);
            ChatResponse response = client.chat(List.of(ChatMessage.user("hi")), List.of());
            assertNull(capturedAuth.get());
            assertEquals("{\"findings\":[]}", response.content());
            assertTrue(response.toolCalls().isEmpty());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void non200StatusThrowsIOException() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] body = "{\"error\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "m", "bad-key", 0.0);
            assertThrows(java.io.IOException.class,
                    () -> client.chat(List.of(ChatMessage.user("hi")), List.of()));
        } finally {
            server.stop(0);
        }
    }
}
