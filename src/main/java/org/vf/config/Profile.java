package org.vf.config;

/**
 * A connection profile from review-agent.toml (AC02).
 *
 * @param name      profile name (local, company, ...)
 * @param kind      "ollama" (native /api/chat) or "openai" (/v1/chat/completions)
 * @param baseUrl   endpoint base URL
 * @param model     model name
 * @param apiKeyEnv name of the environment variable holding the API key (may be null)
 */
public record Profile(String name, String kind, String baseUrl, String model, String apiKeyEnv) {
}
