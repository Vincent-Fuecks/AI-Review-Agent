package org.vf.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.llm.ToolCall;
import org.vf.model.ReviewResult;
import org.vf.parser.ParseException;
import org.vf.parser.ReviewParser;
import org.vf.prompt.Prompt;
import org.vf.tools.Tool;
import org.vf.tools.ToolException;
import org.vf.tools.ToolRegistry;
import org.vf.util.Log;

/**
 * The agentic loop (AC05, AC09, AC10, AC11, AC16):
 * call the LLM, execute requested tools, feed results back, repeat
 * until the model returns a final answer or the iteration limit is reached.
 */
public final class AgentLoop {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final LlmClient client;
    private final ToolRegistry registry;
    private final int maxIterations;

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations) {
        this.client = client;
        this.registry = registry;
        this.maxIterations = maxIterations;
    }

    public ReviewResult run() {
        List<Tool> tools = registry.all();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(Prompt.system()));
        messages.add(ChatMessage.user("Review the repository. Start by calling get_git_diff."));

        for (int iteration = 1; iteration <= maxIterations; iteration++) {
            ChatResponse response;
            try {
                response = client.chat(messages, tools);
            } catch (IOException e) {
                return new ReviewResult(List.of(), false,
                        "LLM request failed: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new ReviewResult(List.of(), false,
                        "Interrupted while waiting for the LLM");
            }

            messages.add(ChatMessage.assistant(response.content(), response.toolCalls()));

            if (response.toolCalls() != null && !response.toolCalls().isEmpty()) {
                for (ToolCall call : response.toolCalls()) {
                    String args = call.arguments() == null ? "{}" : call.arguments().toString();
                    Log.agent("Calling tool: " + call.name());
                    Log.agent("        args=" + args);
                    JsonNode result = executeTool(call);
                    messages.add(ChatMessage.toolResult(call.name(), call.id(), result.toString()));
                }
                Log.info("Tool calls executed (iteration " + iteration + "/" + maxIterations + ")");
            } else {
                Log.agent("Final review generated");
                try {
                    return ReviewParser.parse(response.content());
                } catch (ParseException e) {
                    return new ReviewResult(List.of(), false,
                            "Model returned invalid JSON: " + e.getMessage());
                }
            }
        }

        Log.error("Maximum iterations reached (" + maxIterations + "). Review incomplete.");
        return new ReviewResult(List.of(), true,
                "Maximum iterations reached (" + maxIterations + ")");
    }

    private JsonNode executeTool(ToolCall call) {
        Optional<Tool> tool = registry.get(call.name());
        if (tool.isEmpty()) {
            return errorResult("Unknown tool: " + call.name());
        }
        try {
            return tool.get().execute(call.arguments());
        } catch (ToolException e) {
            return errorResult(e.getMessage());
        }
    }

    private static JsonNode errorResult(String message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("error", message);
        return node;
    }
}
