package org.vf.config;

import java.nio.file.Path;

/**
 * Resolved configuration (US-003). All values come from review-agent.toml;
 * only the API key is resolved from the environment via the referenced
 * {@code api_key_env} variable.
 */
public final class Config {

    public static final int DEFAULT_MAX_AGENT_ITERATIONS = 10;
    public static final int DEFAULT_MAX_JSON_RETRIES = 2;
    public static final int DEFAULT_MAX_REPEATED_TOOL_CALLS = 3;
    public static final int DEFAULT_MAX_CONSECUTIVE_TOOL_ERRORS = 3;
    public static final int DEFAULT_SEARCH_MAX_HITS = 20;
    public static final int DEFAULT_REVIEW_CONTEXT_BUDGET_TOKENS = 8000;
    public static final double DEFAULT_REVIEW_TEMPERATURE = 0.8;
    public static final String DEFAULT_RESULTS_DIR = "results";
    public static final String DEFAULT_BASE_BRANCH = "master";

    private final String profileName;
    private final String kind;
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final String apiKeyEnv;
    private final String baseBranch;
    private final int maxAgentIterations;
    private final int maxJsonRetries;
    private final int maxRepeatedToolCalls;
    private final int maxConsecutiveToolErrors;
    private final int searchMaxHits;
    private final int reviewContextBudgetTokens;
    private final double reviewTemperature;
    private final Path resultsDir;

    public Config(String profileName, String kind, String baseUrl, String model,
                  String apiKey, String apiKeyEnv, String baseBranch,
                  int maxAgentIterations, int maxJsonRetries,
                  int maxRepeatedToolCalls, int maxConsecutiveToolErrors,
                  int searchMaxHits, int reviewContextBudgetTokens,
                  double reviewTemperature, Path resultsDir) {
        this.profileName = profileName;
        this.kind = kind;
        this.baseUrl = baseUrl;
        this.model = model;
        this.apiKey = apiKey;
        this.apiKeyEnv = apiKeyEnv;
        this.baseBranch = baseBranch;
        this.maxAgentIterations = maxAgentIterations;
        this.maxJsonRetries = maxJsonRetries;
        this.maxRepeatedToolCalls = maxRepeatedToolCalls;
        this.maxConsecutiveToolErrors = maxConsecutiveToolErrors;
        this.searchMaxHits = searchMaxHits;
        this.reviewContextBudgetTokens = reviewContextBudgetTokens;
        this.reviewTemperature = reviewTemperature;
        this.resultsDir = resultsDir;
    }

    public static Config fromEnv() {
        return ConfigLoader.load(Path.of("").toAbsolutePath().normalize(), null);
    }

    public String profileName() {
        return profileName;
    }

    /** "ollama" (native /api/chat) or "openai" (/v1/chat/completions). */
    public String kind() {
        return kind;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String model() {
        return model;
    }

    public String apiKey() {
        return apiKey;
    }

    public String apiKeyEnv() {
        return apiKeyEnv;
    }

    /** Base branch used by the git diff tool (default {@code master}). */
    public String baseBranch() {
        return baseBranch;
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
}
