package org.vf.config;

import java.nio.file.Path;
import java.util.Map;

/**
 * Environment-based configuration (AC02, AC11).
 *
 * <ul>
 *   <li>LLM_PROVIDER - ollama (default) or deepseek</li>
 *   <li>OLLAMA_URL - Ollama endpoint, default http://localhost:11434</li>
 *   <li>OLLAMA_MODEL - Ollama model name, required for provider ollama</li>
 *   <li>DEEPSEEK_BASE_URL - default https://api.deepseek.com</li>
 *   <li>DEEPSEEK_API_KEY - required for provider deepseek (falls back to API_KEY)</li>
 *   <li>DEEPSEEK_MODEL - default deepseek-v4-pro</li>
 *   <li>MAX_AGENT_ITERATIONS - loop limit, default 10</li>
 *   <li>MAX_JSON_RETRIES - how often the model may correct invalid JSON, default 2</li>
 *   <li>MAX_REPEATED_TOOL_CALLS - same tool call allowed before aborting, default 3</li>
 *   <li>MAX_CONSECUTIVE_TOOL_ERRORS - failed tool calls in a row before aborting, default 3</li>
 *   <li>SEARCH_MAX_HITS - max search results, default 20</li>
 *   <li>REVIEW_CONTEXT_BUDGET_TOKENS - token budget per chunk, default 8000</li>
 *   <li>REVIEW_TEMPERATURE - temperature for chunk reviews, default 0.8</li>
 *   <li>RESULTS_DIR - directory for result files, default results</li>
 * </ul>
 */
public final class Config {

    public static final String DEFAULT_OLLAMA_URL = "http://localhost:11434";
    public static final String DEFAULT_DEEPSEEK_BASE_URL = "https://api.deepseek.com";
    public static final String DEFAULT_DEEPSEEK_MODEL = "deepseek-v4-pro";
    public static final int DEFAULT_MAX_AGENT_ITERATIONS = 10;
    public static final int DEFAULT_MAX_JSON_RETRIES = 2;
    public static final int DEFAULT_MAX_REPEATED_TOOL_CALLS = 3;
    public static final int DEFAULT_MAX_CONSECUTIVE_TOOL_ERRORS = 3;
    public static final int DEFAULT_SEARCH_MAX_HITS = 20;
    public static final int DEFAULT_REVIEW_CONTEXT_BUDGET_TOKENS = 8000;
    public static final double DEFAULT_REVIEW_TEMPERATURE = 0.8;
    public static final String DEFAULT_RESULTS_DIR = "results";

    private final String llmProvider;
    private final String ollamaUrl;
    private final String ollamaModel;
    private final String deepSeekBaseUrl;
    private final String deepSeekApiKey;
    private final String deepSeekModel;
    private final int maxAgentIterations;
    private final int maxJsonRetries;
    private final int maxRepeatedToolCalls;
    private final int maxConsecutiveToolErrors;
    private final int searchMaxHits;
    private final int reviewContextBudgetTokens;
    private final double reviewTemperature;
    private final Path resultsDir;

    public static Config fromEnv() {
        return new Config(System.getenv());
    }

    Config(Map<String, String> env) {
        this.llmProvider = valueOrDefault(env.get("LLM_PROVIDER"), "ollama")
                .toLowerCase(java.util.Locale.ROOT);
        if (!llmProvider.equals("ollama") && !llmProvider.equals("deepseek")) {
            throw new ConfigException("LLM_PROVIDER must be 'ollama' or 'deepseek', got: " + llmProvider);
        }

        this.ollamaUrl = valueOrDefault(env.get("OLLAMA_URL"), DEFAULT_OLLAMA_URL);
        this.ollamaModel = valueOrDefault(env.get("OLLAMA_MODEL"), null);
        if (llmProvider.equals("ollama") && (ollamaModel == null || ollamaModel.isBlank())) {
            throw new ConfigException(
                    "OLLAMA_MODEL is not set. Set it before running, e.g.: OLLAMA_MODEL=qwen3:1.7b-q4_K_M");
        }

        this.deepSeekBaseUrl = valueOrDefault(env.get("DEEPSEEK_BASE_URL"), DEFAULT_DEEPSEEK_BASE_URL);
        this.deepSeekModel = valueOrDefault(env.get("DEEPSEEK_MODEL"), DEFAULT_DEEPSEEK_MODEL);
        String apiKey = env.get("DEEPSEEK_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = env.get("API_KEY");
        }
        this.deepSeekApiKey = apiKey == null ? null : apiKey.trim();
        if (llmProvider.equals("deepseek") && (deepSeekApiKey == null || deepSeekApiKey.isBlank())) {
            throw new ConfigException(
                    "DEEPSEEK_API_KEY (or API_KEY) must be set when LLM_PROVIDER=deepseek");
        }

        this.maxAgentIterations = parseInt(env.get("MAX_AGENT_ITERATIONS"),
                DEFAULT_MAX_AGENT_ITERATIONS, "MAX_AGENT_ITERATIONS");
        this.maxJsonRetries = parseInt(env.get("MAX_JSON_RETRIES"),
                DEFAULT_MAX_JSON_RETRIES, "MAX_JSON_RETRIES");
        this.maxRepeatedToolCalls = parseInt(env.get("MAX_REPEATED_TOOL_CALLS"),
                DEFAULT_MAX_REPEATED_TOOL_CALLS, "MAX_REPEATED_TOOL_CALLS");
        this.maxConsecutiveToolErrors = parseInt(env.get("MAX_CONSECUTIVE_TOOL_ERRORS"),
                DEFAULT_MAX_CONSECUTIVE_TOOL_ERRORS, "MAX_CONSECUTIVE_TOOL_ERRORS");
        this.searchMaxHits = parseInt(env.get("SEARCH_MAX_HITS"),
                DEFAULT_SEARCH_MAX_HITS, "SEARCH_MAX_HITS");
        this.reviewContextBudgetTokens = parseInt(env.get("REVIEW_CONTEXT_BUDGET_TOKENS"),
                DEFAULT_REVIEW_CONTEXT_BUDGET_TOKENS, "REVIEW_CONTEXT_BUDGET_TOKENS");
        this.reviewTemperature = parseDouble(env.get("REVIEW_TEMPERATURE"),
                DEFAULT_REVIEW_TEMPERATURE, "REVIEW_TEMPERATURE");
        this.resultsDir = Path.of(valueOrDefault(env.get("RESULTS_DIR"), DEFAULT_RESULTS_DIR));
    }

    public String llmProvider() {
        return llmProvider;
    }

    public String ollamaUrl() {
        return ollamaUrl;
    }

    public String ollamaModel() {
        return ollamaModel;
    }

    public String deepSeekBaseUrl() {
        return deepSeekBaseUrl;
    }

    public String deepSeekApiKey() {
        return deepSeekApiKey;
    }

    public String deepSeekModel() {
        return deepSeekModel;
    }

    public int maxAgentIterations() {
        return maxAgentIterations;
    }

    public int maxJsonRetries() {
        return maxJsonRetries;
    }

    public int maxRepeatedToolCalls() {
        return maxRepeatedToolCalls;
    }

    public int maxConsecutiveToolErrors() {
        return maxConsecutiveToolErrors;
    }

    public int searchMaxHits() {
        return searchMaxHits;
    }

    public int reviewContextBudgetTokens() {
        return reviewContextBudgetTokens;
    }

    public double reviewTemperature() {
        return reviewTemperature;
    }

    public Path resultsDir() {
        return resultsDir;
    }

    private static String valueOrDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }

    private static int parseInt(String value, int defaultValue, String name) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigException(name + " must be an integer, got: " + value);
        }
    }

    private static double parseDouble(String value, double defaultValue, String name) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigException(name + " must be a number, got: " + value);
        }
    }
}
