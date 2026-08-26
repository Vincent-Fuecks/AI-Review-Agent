package org.vf.llm;

import java.util.List;

/**
 * Response of one LLM call.
 *
 * @param content    assistant text (empty when tool calls are returned)
 * @param toolCalls  tool calls requested by the model (may be empty)
 * @param doneReason raw done_reason from the backend
 */
public record ChatResponse(String content, List<ToolCall> toolCalls, String doneReason) {
}
