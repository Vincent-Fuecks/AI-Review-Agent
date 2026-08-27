package org.vf.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.vf.util.RunLog;
import org.vf.util.SecretRedactor;

/**
 * The agentic loop (AC05, AC09, AC10, AC11, AC16): call the LLM, execute the
 * requested tools, feed results back, repeat until the model returns a final
 * answer or a safety limit is reached.
 *
 * <p>Hardened against model errors:</p>
 * <ul>
 *   <li>transient LLM request errors are retried once,</li>
 *   <li>invalid final JSON is fed back to the model for correction
 *       (up to {@code maxJsonRetries} attempts),</li>
 *   <li>repeated identical tool calls are detected and abort the loop,</li>
 *   <li>consecutive failed tool calls (unknown tool / tool exception) abort
 *       the loop.</li>
 * </ul>
 */
public final class AgentLoop {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long RETRY_DELAY_MS = 500;

    private final LlmClient client;
    private final ToolRegistry registry;
    private final int maxIterations;
    private final int maxJsonRetries;
    private final int maxRepeatedToolCalls;
    private final int maxConsecutiveToolErrors;
    private final RunLog runLog;

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations) {
        this(client, registry, maxIterations, null);
    }

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations, RunLog runLog) {
        this(client, registry, maxIterations, 2, 3, 3, runLog);
    }

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations,
                     int maxJsonRetries, int maxRepeatedToolCalls, int maxConsecutiveToolErrors) {
        this(client, registry, maxIterations, maxJsonRetries, maxRepeatedToolCalls,
                maxConsecutiveToolErrors, null);
    }

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations,
                     int maxJsonRetries, int maxRepeatedToolCalls, int maxConsecutiveToolErrors,
                     RunLog runLog) {
        this.client = client;
        this.registry = registry;
        this.maxIterations = maxIterations;
        this.maxJsonRetries = maxJsonRetries;
        this.maxRepeatedToolCalls = maxRepeatedToolCalls;
        this.maxConsecutiveToolErrors = maxConsecutiveToolErrors;
        this.runLog = runLog;
    }

    public ReviewResult run() {
        List<Tool> tools = registry.all();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(Prompt.system()));
        messages.add(ChatMessage.user("Review the repository. Start by calling get_git_diff."));

        Map<String, Integer> toolCallCounts = new HashMap<>();
        int jsonRetriesLeft = maxJsonRetries;
        int consecutiveToolErrors = 0;

        logEvent("context_reset", "agentic_loop", null, null, payload()
                .put("reason", "run_start"));

        for (int iteration = 1; iteration <= maxIterations; iteration++) {
            logEvent("llm_request", "agentic_loop", iteration, null, payload()
                    .put("messages", messages.size())
                    .put("tools", tools.size())
                    .put("estimated_chars", messages.stream()
                            .mapToInt(m -> m.content() == null ? 0 : m.content().length())
                            .sum()));

            ChatResponse response;
            try {
                response = chatWithRetry(messages, tools);
            } catch (IOException e) {
                return new ReviewResult(List.of(), false,
                        "LLM request failed: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new ReviewResult(List.of(), false,
                        "Interrupted while waiting for the LLM");
            }

            logModelResponse(iteration, response);
            messages.add(ChatMessage.assistant(response.content(), response.toolCalls()));

            if (response.toolCalls() != null && !response.toolCalls().isEmpty()) {
                for (ToolCall call : response.toolCalls()) {
                    if (call.name() == null || call.name().isBlank()) {
                        consecutiveToolErrors++;
                        Log.error("Model returned a tool call without a name");
                        logEvent("tool_rejection", "agentic_loop", iteration, null, payload()
                                .putNull("name")
                                .put("reason", "Tool call without a name"));
                        messages.add(ChatMessage.toolResult(null, call.id(),
                                SecretRedactor.redact(rejectedToolResult(
                                        null, "Tool call without a name", registry).toString())));
                        if (abortAfterToolErrors(consecutiveToolErrors)) {
                            return incomplete("Too many consecutive tool errors ("
                                    + consecutiveToolErrors + ")");
                        }
                        continue;
                    }

                    String args = call.arguments() == null ? "{}" : call.arguments().toString();
                    String callKey = call.name() + "|" + args;
                    int occurrences = toolCallCounts.merge(callKey, 1, Integer::sum);
                    if (occurrences > maxRepeatedToolCalls) {
                        Log.error("Repeated tool call detected (" + occurrences + "x): "
                                + call.name() + " " + SecretRedactor.redact(args)
                                + ". Aborting to avoid a loop.");
                        return incomplete("Repeated tool call detected: " + call.name()
                                + " " + args);
                    }

                    Log.agent("Calling tool: " + call.name());
                    Log.agent("        args=" + SecretRedactor.redact(args));
                    logEvent("tool_call", "agentic_loop", iteration, null, payload()
                            .put("name", call.name())
                            .set("arguments", call.arguments() == null
                                    ? MAPPER.createObjectNode() : call.arguments()));
                    ToolExecution execution = executeTool(call);
                    if (execution.failed()) {
                        consecutiveToolErrors++;
                        Log.error("[SECURITY] Tool call rejected: " + call.name() + " - "
                                + SecretRedactor.redact(errorText(execution.result())));
                    } else {
                        consecutiveToolErrors = 0;
                    }
                    logEvent(execution.failed() ? "tool_rejection" : "tool_result",
                            "agentic_loop", iteration, null, payload()
                                    .put("name", call.name())
                                    .put("success", !execution.failed())
                                    .set("result", execution.result()));
                    messages.add(ChatMessage.toolResult(call.name(), call.id(),
                            SecretRedactor.redact(execution.result().toString())));

                    if (abortAfterToolErrors(consecutiveToolErrors)) {
                        Log.error("Aborting after " + consecutiveToolErrors
                                + " consecutive failed tool calls.");
                        return incomplete("Too many consecutive tool errors ("
                                + consecutiveToolErrors + ")");
                    }
                }
                Log.info("Tool calls executed (iteration " + iteration + "/" + maxIterations + ")");
            } else {
                Log.agent("Final review generated");
                try {
                    ReviewResult parsed = ReviewParser.parse(response.content());
                    logEvent("final_answer", "agentic_loop", iteration, null, payload()
                            .put("success", true)
                            .put("findings", parsed.findings() == null ? 0 : parsed.findings().size()));
                    return parsed;
                } catch (ParseException e) {
                    logEvent("final_answer", "agentic_loop", iteration, null, payload()
                            .put("success", false)
                            .put("error", e.getMessage()));
                    if (jsonRetriesLeft > 0) {
                        jsonRetriesLeft--;
                        Log.agent("Final answer invalid JSON (" + e.getMessage()
                                + "). Asking the model to correct it (" + jsonRetriesLeft
                                + " retries left).");
                        logEvent("json_retry", "agentic_loop", iteration, null, payload()
                                .put("error", e.getMessage())
                                .put("retries_left", jsonRetriesLeft));
                        messages.add(ChatMessage.user(
                                "Your previous answer was not valid JSON: " + e.getMessage()
                                        + "\nReply with ONLY the corrected JSON object, nothing else."));
                        continue;
                    }
                    return new ReviewResult(List.of(), false,
                            "Model returned invalid JSON: " + e.getMessage());
                }
            }
        }

        Log.error("Maximum iterations reached (" + maxIterations + "). Review incomplete.");
        return new ReviewResult(List.of(), true,
                "Maximum iterations reached (" + maxIterations + ")");
    }

    private ChatResponse chatWithRetry(List<ChatMessage> messages, List<Tool> tools)
            throws IOException, InterruptedException {
        try {
            return client.chat(messages, tools);
        } catch (IOException first) {
            Log.agent("LLM request failed (" + first.getMessage() + "). Retrying once.");
            try {
                Thread.sleep(RETRY_DELAY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw first;
            }
            return client.chat(messages, tools);
        }
    }

    private boolean abortAfterToolErrors(int consecutiveToolErrors) {
        return maxConsecutiveToolErrors > 0 && consecutiveToolErrors >= maxConsecutiveToolErrors;
    }

    private ReviewResult incomplete(String reason) {
        Log.error(reason + ". Review incomplete.");
        return new ReviewResult(List.of(), true, reason);
    }

    private ToolExecution executeTool(ToolCall call) {
        Optional<Tool> tool = registry.get(call.name());
        if (tool.isEmpty()) {
            return new ToolExecution(rejectedToolResult(
                    call.name(), "Unknown tool: " + call.name(), registry), true);
        }
        String validationError = validateArguments(tool.get(), call.arguments());
        if (validationError != null) {
            return new ToolExecution(rejectedToolResult(
                    call.name(), validationError, registry), true);
        }
        try {
            return new ToolExecution(tool.get().execute(call.arguments()), false);
        } catch (ToolException e) {
            return new ToolExecution(rejectedToolResult(call.name(), e.getMessage(), registry), true);
        }
    }

    /**
     * Builds the feedback returned to the model when a tool call is rejected
     * (US-006): the reason, the rejected tool name (omitted when the call had
     * no name) and the full list of allowed tools from the registry, including
     * the statement that all other tool calls are always rejected.
     */
    private static JsonNode rejectedToolResult(String toolName, String reason, ToolRegistry registry) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("error", reason);
        if (toolName != null && !toolName.isBlank()) {
            node.put("rejected_tool", toolName);
        }
        ArrayNode allowed = node.putArray("allowed_tools");
        for (Tool tool : registry.all()) {
            ObjectNode entry = allowed.addObject();
            entry.put("name", tool.name());
            entry.put("description", tool.description());
            entry.set("parameters", tool.parametersSchema());
        }
        node.put("hint", "Only the listed tools are allowed and will be executed. "
                + "All other tool calls are always rejected.");
        return node;
    }

    /**
     * Lightweight V0 argument validation (US-006 AC04): required fields must
     * be present and non-blank, and fields declared as {@code string} in the
     * parameter schema must actually be strings. Extra fields are ignored.
     *
     * @return the rejection reason, or {@code null} when the arguments are acceptable
     */
    private static String validateArguments(Tool tool, JsonNode arguments) {
        JsonNode schema = tool.parametersSchema();
        if (schema == null) {
            return null;
        }
        JsonNode required = schema.get("required");
        if (required == null || !required.isArray()) {
            return null;
        }
        JsonNode properties = schema.get("properties");
        for (JsonNode field : required) {
            String name = field.asText();
            JsonNode value = arguments == null ? null : arguments.get(name);
            if (value == null || value.isNull() || (value.isValueNode() && value.asText().isBlank())) {
                return "Missing required argument: " + name;
            }
            JsonNode property = properties == null ? null : properties.get(name);
            JsonNode type = property == null ? null : property.get("type");
            if (type != null && "string".equals(type.asText()) && !value.isTextual()) {
                return "Invalid argument '" + name + "': expected a string";
            }
        }
        return null;
    }

    private static String errorText(JsonNode result) {
        JsonNode error = result == null ? null : result.get("error");
        return error == null ? result == null ? "" : result.toString() : error.asText("");
    }

    private void logEvent(String event, String phase, Integer iteration, Integer chunk, JsonNode payload) {
        if (runLog != null) {
            runLog.event(event, phase, iteration, chunk, payload);
        }
    }

    private static ObjectNode payload() {
        return MAPPER.createObjectNode();
    }

    private void logModelResponse(int iteration, ChatResponse response) {
        if (runLog == null) {
            return;
        }
        ObjectNode node = payload();
        node.put("content", response.content() == null ? "" : response.content());
        ArrayNode calls = node.putArray("tool_calls");
        if (response.toolCalls() != null) {
            for (ToolCall call : response.toolCalls()) {
                ObjectNode entry = calls.addObject();
                entry.put("name", call.name() == null ? "" : call.name());
                entry.set("arguments", call.arguments() == null
                        ? MAPPER.createObjectNode() : call.arguments());
            }
        }
        logEvent("model_response", "agentic_loop", iteration, null, node);
    }

    private record ToolExecution(JsonNode result, boolean failed) {
    }
}
