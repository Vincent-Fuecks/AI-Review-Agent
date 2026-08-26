package org.vf.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations) {
        this(client, registry, maxIterations, 2, 3, 3);
    }

    public AgentLoop(LlmClient client, ToolRegistry registry, int maxIterations,
                     int maxJsonRetries, int maxRepeatedToolCalls, int maxConsecutiveToolErrors) {
        this.client = client;
        this.registry = registry;
        this.maxIterations = maxIterations;
        this.maxJsonRetries = maxJsonRetries;
        this.maxRepeatedToolCalls = maxRepeatedToolCalls;
        this.maxConsecutiveToolErrors = maxConsecutiveToolErrors;
    }

    public ReviewResult run() {
        List<Tool> tools = registry.all();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(Prompt.system()));
        messages.add(ChatMessage.user("Review the repository. Start by calling get_git_diff."));

        Map<String, Integer> toolCallCounts = new HashMap<>();
        int jsonRetriesLeft = maxJsonRetries;
        int consecutiveToolErrors = 0;

        for (int iteration = 1; iteration <= maxIterations; iteration++) {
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

            messages.add(ChatMessage.assistant(response.content(), response.toolCalls()));

            if (response.toolCalls() != null && !response.toolCalls().isEmpty()) {
                for (ToolCall call : response.toolCalls()) {
                    if (call.name() == null || call.name().isBlank()) {
                        consecutiveToolErrors++;
                        Log.error("Model returned a tool call without a name");
                        messages.add(ChatMessage.toolResult(null, call.id(),
                                errorResult("Tool call without a name").toString()));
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
                    ToolExecution execution = executeTool(call);
                    if (execution.failed()) {
                        consecutiveToolErrors++;
                        Log.error("[SECURITY] Tool call rejected: " + call.name() + " - "
                                + SecretRedactor.redact(errorText(execution.result())));
                    } else {
                        consecutiveToolErrors = 0;
                    }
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
                    return ReviewParser.parse(response.content());
                } catch (ParseException e) {
                    if (jsonRetriesLeft > 0) {
                        jsonRetriesLeft--;
                        Log.agent("Final answer invalid JSON (" + e.getMessage()
                                + "). Asking the model to correct it (" + jsonRetriesLeft
                                + " retries left).");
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
            Log.error("[SECURITY] Model attempted to call unknown tool: " + call.name());
            return new ToolExecution(errorResult("Unknown tool: " + call.name()), true);
        }
        try {
            return new ToolExecution(tool.get().execute(call.arguments()), false);
        } catch (ToolException e) {
            return new ToolExecution(errorResult(e.getMessage()), true);
        }
    }

    private static String errorText(JsonNode result) {
        JsonNode error = result == null ? null : result.get("error");
        return error == null ? result == null ? "" : result.toString() : error.asText("");
    }

    private record ToolExecution(JsonNode result, boolean failed) {
    }

    private static JsonNode errorResult(String message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("error", message);
        return node;
    }
}
