package org.vf.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigTest {

    @Test
    void defaultsAreUsedWhenEnvIsEmpty() {
        Config config = new Config(Map.of("OLLAMA_MODEL", "qwen3:1.7b-q4_K_M"));
        assertEquals("http://localhost:11434", config.ollamaUrl());
        assertEquals(10, config.maxAgentIterations());
        assertEquals(20, config.searchMaxHits());
        assertEquals("results", config.resultsDir().toString());
    }

    @Test
    void envOverridesAreApplied() {
        Config config = new Config(Map.of(
                "OLLAMA_MODEL", "my-model",
                "OLLAMA_URL", "http://localhost:9999",
                "MAX_AGENT_ITERATIONS", "3",
                "SEARCH_MAX_HITS", "5",
                "RESULTS_DIR", "out/results"));
        assertEquals("my-model", config.ollamaModel());
        assertEquals("http://localhost:9999", config.ollamaUrl());
        assertEquals(3, config.maxAgentIterations());
        assertEquals(5, config.searchMaxHits());
        assertEquals("out/results", config.resultsDir().toString());
    }

    @Test
    void missingModelThrows() {
        assertThrows(ConfigException.class, () -> new Config(Map.of()));
    }

    @Test
    void blankModelThrows() {
        assertThrows(ConfigException.class, () -> new Config(Map.of("OLLAMA_MODEL", "  ")));
    }

    @Test
    void invalidIterationsThrows() {
        assertThrows(ConfigException.class,
                () -> new Config(Map.of("OLLAMA_MODEL", "m", "MAX_AGENT_ITERATIONS", "abc")));
    }

    @Test
    void defaultsToOllamaProvider() {
        Config config = new Config(Map.of("OLLAMA_MODEL", "m"));
        assertEquals("ollama", config.llmProvider());
    }

    @Test
    void deepSeekProviderUsesDefaultsAndApiKeyFallback() {
        Config config = new Config(Map.of("LLM_PROVIDER", "deepseek", "API_KEY", "sk-test"));
        assertEquals("deepseek", config.llmProvider());
        assertEquals("https://api.deepseek.com", config.deepSeekBaseUrl());
        assertEquals("deepseek-v4-pro", config.deepSeekModel());
        assertEquals("sk-test", config.deepSeekApiKey());
    }

    @Test
    void deepSeekProviderUsesDedicatedApiKeyFirst() {
        Config config = new Config(Map.of(
                "LLM_PROVIDER", "deepseek",
                "DEEPSEEK_API_KEY", "sk-dedicated",
                "API_KEY", "sk-fallback"));
        assertEquals("sk-dedicated", config.deepSeekApiKey());
    }

    @Test
    void deepSeekModelCanBeOverridden() {
        Config config = new Config(Map.of(
                "LLM_PROVIDER", "deepseek",
                "DEEPSEEK_API_KEY", "k",
                "DEEPSEEK_MODEL", "deepseek-v4-flash"));
        assertEquals("deepseek-v4-flash", config.deepSeekModel());
    }

    @Test
    void deepSeekProviderRequiresApiKey() {
        assertThrows(ConfigException.class, () -> new Config(Map.of("LLM_PROVIDER", "deepseek")));
    }

    @Test
    void invalidProviderThrows() {
        assertThrows(ConfigException.class,
                () -> new Config(Map.of("LLM_PROVIDER", "claude", "OLLAMA_MODEL", "m")));
    }

    @Test
    void reviewBudgetDefaultsAreApplied() {
        Config config = new Config(Map.of("OLLAMA_MODEL", "m"));
        assertEquals(8000, config.reviewContextBudgetTokens());
        assertEquals(0.8, config.reviewTemperature(), 0.0001);
    }

    @Test
    void reviewBudgetCanBeOverridden() {
        Config config = new Config(Map.of(
                "OLLAMA_MODEL", "m",
                "REVIEW_CONTEXT_BUDGET_TOKENS", "2000",
                "REVIEW_TEMPERATURE", "0.3"));
        assertEquals(2000, config.reviewContextBudgetTokens());
        assertEquals(0.3, config.reviewTemperature(), 0.0001);
    }

    @Test
    void invalidTemperatureThrows() {
        assertThrows(ConfigException.class,
                () -> new Config(Map.of("OLLAMA_MODEL", "m", "REVIEW_TEMPERATURE", "abc")));
    }

    @Test
    void agentResilienceDefaultsAreApplied() {
        Config config = new Config(Map.of("OLLAMA_MODEL", "m"));
        assertEquals(2, config.maxJsonRetries());
        assertEquals(3, config.maxRepeatedToolCalls());
        assertEquals(3, config.maxConsecutiveToolErrors());
    }

    @Test
    void agentResilienceCanBeOverridden() {
        Config config = new Config(Map.of(
                "OLLAMA_MODEL", "m",
                "MAX_JSON_RETRIES", "5",
                "MAX_REPEATED_TOOL_CALLS", "4",
                "MAX_CONSECUTIVE_TOOL_ERRORS", "2"));
        assertEquals(5, config.maxJsonRetries());
        assertEquals(4, config.maxRepeatedToolCalls());
        assertEquals(2, config.maxConsecutiveToolErrors());
    }
}
