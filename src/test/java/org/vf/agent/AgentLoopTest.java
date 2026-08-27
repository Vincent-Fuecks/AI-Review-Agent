package org.vf.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.llm.ToolCall;
import org.vf.model.ReviewResult;
import org.vf.tools.Tool;
import org.vf.tools.ToolRegistry;
import org.vf.util.RunLog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String EMPTY_FINDINGS = "{\"findings\":[]}";

    private static class ScriptedClient implements LlmClient {
        private final List<ChatResponse> script;
        private final List<List<ChatMessage>> calls = new ArrayList<>();
        private int index = 0;

        ScriptedClient(List<ChatResponse> script) {
            this.script = script;
        }

        @Override
        public ChatResponse chat(List<ChatMessage> messages, List<Tool> tools)
                throws IOException {
            calls.add(new ArrayList<>(messages));
            if (script.isEmpty()) {
                return new ChatResponse(EMPTY_FINDINGS, List.of(), "stop");
            }
            ChatResponse response = script.get(Math.min(index, script.size() - 1));
            index++;
            return response;
        }
    }

    private static String toolResultContent(List<ChatMessage> messages) {
        return messages.stream()
                .filter(message -> "tool".equals(message.role()))
                .map(ChatMessage::content)
                .reduce((first, second) -> second)
                .orElse("");
    }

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
                return MAPPER.createObjectNode();
            }

            @Override
            public JsonNode execute(JsonNode arguments) {
                return MAPPER.createObjectNode().put("ok", true);
            }
        };
    }

    @Test
    void executesToolCallsAndParsesFinalAnswer() {
        ToolRegistry registry = new ToolRegistry();
        AtomicInteger executions = new AtomicInteger();
        registry.register(new Tool() {
            @Override
            public String name() {
                return "get_git_diff";
            }

            @Override
            public String description() {
                return "d";
            }

            @Override
            public JsonNode parametersSchema() {
                return MAPPER.createObjectNode();
            }

            @Override
            public JsonNode execute(JsonNode arguments) {
                executions.incrementAndGet();
                return MAPPER.createObjectNode().put("diff", "x");
            }
        });

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("get_git_diff", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, registry, 10).run();

        assertEquals(1, executions.get());
        assertEquals(0, result.findings().size());
        assertNull(result.error());
    }

    @Test
    void parsesImmediateFinalAnswerWithoutToolCalls() {
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("""
                        {"findings":[{"severity":"HIGH","file":"f","line":1,
                        "title":"t","description":"d","recommendation":"r"}]}
                        """, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, new ToolRegistry(), 10).run();
        assertEquals(1, result.findings().size());
    }

    @Test
    void invalidFinalJsonYieldsError() {
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("I cannot do that.", List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, new ToolRegistry(), 10).run();
        assertNotNull(result.error());
        assertTrue(result.error().contains("invalid JSON"));
    }

    @Test
    void stopsAtMaxIterations() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummyTool("get_git_diff"));

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("get_git_diff", MAPPER.createObjectNode())), "tool_calls")));

        ReviewResult result = new AgentLoop(client, registry, 3).run();
        assertTrue(Boolean.TRUE.equals(result.incomplete()));
        assertNotNull(result.error());
        assertTrue(result.error().contains("Maximum iterations"));
    }

    @Test
    void unknownToolGetsAllowedToolsFeedbackAndLoopContinues() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummyTool("get_git_diff"));
        registry.register(dummyTool("get_file"));

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("unknown_tool", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, registry, 10).run();
        assertEquals(0, result.findings().size());
        assertNull(result.error());

        String feedback = toolResultContent(client.calls.get(1));
        assertTrue(feedback.contains("\"error\":\"Unknown tool: unknown_tool\""));
        assertTrue(feedback.contains("\"rejected_tool\":\"unknown_tool\""));
        assertTrue(feedback.contains("allowed_tools"));
        assertTrue(feedback.contains("get_git_diff"));
        assertTrue(feedback.contains("get_file"));
        assertTrue(feedback.contains("always rejected"));
    }

    @Test
    void invalidArgumentsGetSchemaFeedbackAndLoopContinues() {
        ToolRegistry registry = new ToolRegistry();
        AtomicInteger executions = new AtomicInteger();
        registry.register(new Tool() {
            @Override
            public String name() {
                return "get_file";
            }

            @Override
            public String description() {
                return "reads a file";
            }

            @Override
            public JsonNode parametersSchema() {
                ObjectNode schema = MAPPER.createObjectNode();
                schema.put("type", "object");

                ObjectNode path = MAPPER.createObjectNode();
                path.put("type", "string");
                ObjectNode properties = MAPPER.createObjectNode();
                properties.set("path", path);
                schema.set("properties", properties);

                ArrayNode required = MAPPER.createArrayNode();
                required.add("path");
                schema.set("required", required);
                return schema;
            }

            @Override
            public JsonNode execute(JsonNode arguments) {
                executions.incrementAndGet();
                return MAPPER.createObjectNode().put("ok", true);
            }
        });

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("get_file", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse("", List.of(new ToolCall("get_file", MAPPER.createObjectNode().put("path", 123))), "tool_calls"),
                new ChatResponse("", List.of(new ToolCall("get_file", MAPPER.createObjectNode().put("path", "A.java"))), "tool_calls"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, registry, 10).run();
        assertNull(result.error());
        assertEquals(1, executions.get());

        String missingFeedback = toolResultContent(client.calls.get(1));
        assertTrue(missingFeedback.contains("Missing required argument: path"));
        assertTrue(missingFeedback.contains("allowed_tools"));
        assertTrue(missingFeedback.contains("\"required\":[\"path\"]"));

        String typeFeedback = toolResultContent(client.calls.get(2));
        assertTrue(typeFeedback.contains("expected a string"));
        assertTrue(typeFeedback.contains("\"rejected_tool\":\"get_file\""));
    }

    @Test
    void namelessToolCallIsRejectedWithoutRejectedToolField() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummyTool("get_git_diff"));

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall(null, MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, registry, 10).run();
        assertNull(result.error());

        String feedback = toolResultContent(client.calls.get(1));
        assertTrue(feedback.contains("Tool call without a name"));
        assertTrue(feedback.contains("allowed_tools"));
        assertFalse(feedback.contains("rejected_tool"));
    }

    @Test
    void emitsStructuredRunLogEvents(@TempDir Path tmp) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummyTool("get_git_diff"));

        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("unknown_tool", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse("", List.of(new ToolCall("get_git_diff", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse("not json", List.of(), "stop"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        RunLog runLog = new RunLog(tmp, "agentic");
        try {
            ReviewResult result = new AgentLoop(client, registry, 10, runLog).run();
            assertNull(result.error());
        } finally {
            runLog.close();
        }

        List<JsonNode> events = readEvents(tmp);
        List<String> types = events.stream().map(n -> n.get("event").asText()).toList();

        assertTrue(types.contains("context_reset"));
        assertTrue(types.contains("llm_request"));
        assertTrue(types.contains("model_response"));
        assertTrue(types.contains("tool_call"));
        assertTrue(types.contains("tool_rejection"));
        assertTrue(types.contains("tool_result"));
        assertTrue(types.contains("json_retry"));
        assertTrue(types.contains("final_answer"));

        assertEquals("run_start",
                eventsOfType(events, "context_reset").get(0).get("payload").get("reason").asText());
    }

    private static List<JsonNode> eventsOfType(List<JsonNode> events, String type) {
        return events.stream()
                .filter(node -> type.equals(node.get("event").asText()))
                .toList();
    }

    private static List<JsonNode> readEvents(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            Path file = files.findFirst().orElseThrow();
            List<JsonNode> events = new ArrayList<>();
            for (String line : Files.readAllLines(file)) {
                events.add(MAPPER.readTree(line));
            }
            return events;
        }
    }

    @Test
    void invalidFinalJsonIsCorrectedAfterRetry() {
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("not json", List.of(), "stop"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, new ToolRegistry(), 10, 2, 3, 3).run();
        assertEquals(0, result.findings().size());
        assertNull(result.error());
    }

    @Test
    void jsonRetriesExhaustedYieldsError() {
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("still not json", List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, new ToolRegistry(), 10, 1, 3, 3).run();
        assertNotNull(result.error());
        assertTrue(result.error().contains("invalid JSON"));
    }

    @Test
    void repeatedToolCallAbortsLoop() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummyTool("get_git_diff"));
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("get_git_diff", MAPPER.createObjectNode())), "tool_calls")));

        ReviewResult result = new AgentLoop(client, registry, 10, 2, 2, 3).run();
        assertTrue(Boolean.TRUE.equals(result.incomplete()));
        assertTrue(result.error().contains("Repeated tool call"));
    }

    @Test
    void consecutiveToolErrorsAbortLoop() {
        ToolRegistry registry = new ToolRegistry();
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("unknown_tool", MAPPER.createObjectNode())), "tool_calls")));

        ReviewResult result = new AgentLoop(client, registry, 10, 2, 3, 2).run();
        assertTrue(Boolean.TRUE.equals(result.incomplete()));
        assertTrue(result.error().contains("consecutive tool errors"));
    }

    @Test
    void transientIoErrorIsRetried() {
        AtomicInteger calls = new AtomicInteger();
        LlmClient flaky = (messages, tools) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IOException("connection reset");
            }
            return new ChatResponse(EMPTY_FINDINGS, List.of(), "stop");
        };

        ReviewResult result = new AgentLoop(flaky, new ToolRegistry(), 10).run();
        assertEquals(2, calls.get());
        assertEquals(0, result.findings().size());
        assertNull(result.error());
    }
}
