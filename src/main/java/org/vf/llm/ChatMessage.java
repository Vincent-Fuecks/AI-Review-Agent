package org.vf.llm;

import java.util.List;

/**
 * A single chat message sent to the LLM.
 *
 * @param role        system | user | assistant | tool
 * @param content     message content (may be empty for assistant tool calls)
 * @param toolName    tool name for role = tool (Ollama)
 * @param toolCallId  tool call id for role = tool (OpenAI-compatible APIs)
 * @param toolCalls   tool calls for role = assistant
 */
public record ChatMessage(String role, String content, String toolName, String toolCallId,
                          List<ToolCall> toolCalls) {

    public static ChatMessage system(String content) {
        return new ChatMessage("system", content, null, null, null);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage("user", content, null, null, null);
    }

    public static ChatMessage assistant(String content, List<ToolCall> toolCalls) {
        return new ChatMessage("assistant", content, null, null, toolCalls);
    }

    public static ChatMessage toolResult(String toolName, String toolCallId, String content) {
        return new ChatMessage("tool", content, toolName, toolCallId, null);
    }
}
