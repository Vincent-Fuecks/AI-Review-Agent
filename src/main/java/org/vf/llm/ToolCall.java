package org.vf.llm;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A tool call requested by the model.
 *
 * @param id        backend tool call id (OpenAI-compatible APIs require it
 *                  when returning the tool result); may be null for Ollama
 * @param name      tool name
 * @param arguments tool arguments as JSON
 */
public record ToolCall(String id, String name, JsonNode arguments) {

    public ToolCall(String name, JsonNode arguments) {
        this(null, name, arguments);
    }
}
