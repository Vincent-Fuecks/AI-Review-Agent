package org.vf.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.llm.ToolCall;
import org.vf.model.ReviewResult;
import org.vf.tools.Tool;
import org.vf.tools.ToolRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String EMPTY_FINDINGS = "{\"findings\":[]}";

    private static class ScriptedClient implements LlmClient {
        private final List<ChatResponse> script;
        private int index = 0;

        ScriptedClient(List<ChatResponse> script) {
            this.script = script;
        }

        @Override
        public ChatResponse chat(List<ChatMessage> messages, List<Tool> tools)
                throws IOException {
            if (script.isEmpty()) {
                return new ChatResponse(EMPTY_FINDINGS, List.of(), "stop");
            }
            ChatResponse response = script.get(Math.min(index, script.size() - 1));
            index++;
            return response;
        }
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
    void unknownToolReturnsErrorToModelAndContinues() {
        ToolRegistry registry = new ToolRegistry();
        ScriptedClient client = new ScriptedClient(List.of(
                new ChatResponse("", List.of(new ToolCall("unknown_tool", MAPPER.createObjectNode())), "tool_calls"),
                new ChatResponse(EMPTY_FINDINGS, List.of(), "stop")));

        ReviewResult result = new AgentLoop(client, registry, 10).run();
        assertEquals(0, result.findings().size());
        assertNull(result.error());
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
