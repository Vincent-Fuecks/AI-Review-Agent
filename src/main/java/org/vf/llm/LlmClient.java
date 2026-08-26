package org.vf.llm;

import java.io.IOException;
import java.util.List;

import org.vf.tools.Tool;

/**
 * Abstraction over the LLM backend so the agent loop can be tested
 * with a fake client.
 */
public interface LlmClient {

    ChatResponse chat(List<ChatMessage> messages, List<Tool> tools) throws IOException, InterruptedException;
}
