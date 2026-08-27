package org.vf.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigLoaderTest {

    private static final String TOML = """
            max_agent_iterations = 7
            max_json_retries = 5
            max_repeated_tool_calls = 4
            max_consecutive_tool_errors = 2
            search_max_hits = 33
            review_context_budget_tokens = 2000
            review_temperature = 0.3
            results_dir = "out/results"

            [[profiles]]
            name = "local"
            kind = "ollama"
            base_url = "http://localhost:11434"
            model = "qwen3:1.7b-q4_K_M"

            [[profiles]]
            name = "company"
            kind = "openai"
            base_url = "https://ollama.company.internal"
            model = "company-review-model"
            api_key_env = "COMPANY_OLLAMA_API_KEY"
            """;

    @TempDir
    Path projectDir;

    private Path writeConfig(String content) throws Exception {
        Path file = projectDir.resolve("review-agent.toml");
        Files.writeString(file, content);
        return file;
    }

    @Test
    void loadsLocalProfileByDefault() throws Exception {
        writeConfig(TOML);
        Config config = ConfigLoader.load(projectDir, null, Map.of());
        assertEquals("local", config.profileName());
        assertEquals("ollama", config.kind());
        assertEquals("http://localhost:11434", config.baseUrl());
        assertEquals("qwen3:1.7b-q4_K_M", config.model());
        assertNull(config.apiKey());
    }

    @Test
    void loadsGlobalSettingsFromFile() throws Exception {
        writeConfig(TOML);
        Config config = ConfigLoader.load(projectDir, null, Map.of());
        assertEquals(7, config.maxAgentIterations());
        assertEquals(5, config.maxJsonRetries());
        assertEquals(4, config.maxRepeatedToolCalls());
        assertEquals(2, config.maxConsecutiveToolErrors());
        assertEquals(33, config.searchMaxHits());
        assertEquals(2000, config.reviewContextBudgetTokens());
        assertEquals(0.3, config.reviewTemperature(), 0.0001);
        assertEquals("out/results", config.resultsDir().toString());
        assertEquals("master", config.baseBranch());
    }

    @Test
    void loadsBaseBranchFromFile() throws Exception {
        writeConfig("""
                base_branch = "main"
                [[profiles]]
                name = "local"
                kind = "ollama"
                base_url = "http://localhost:11434"
                model = "qwen3:1.7b-q4_K_M"
                """);
        Config config = ConfigLoader.load(projectDir, null, Map.of());
        assertEquals("main", config.baseBranch());
    }

    @Test
    void loadsDeepSeekProfile() throws Exception {
        writeConfig("""
                [[profiles]]
                name = "local"
                kind = "ollama"
                base_url = "http://localhost:11434"
                model = "qwen3:1.7b-q4_K_M"

                [[profiles]]
                name = "deepseek"
                kind = "openai"
                base_url = "https://api.deepseek.com"
                model = "deepseek-chat"
                api_key_env = "DEEPSEEK_API_KEY"
                """);
        Config config = ConfigLoader.load(projectDir, "deepseek",
                Map.of("DEEPSEEK_API_KEY", "sk-deepseek-test"));
        assertEquals("deepseek", config.profileName());
        assertEquals("openai", config.kind());
        assertEquals("https://api.deepseek.com", config.baseUrl());
        assertEquals("deepseek-chat", config.model());
        assertEquals("sk-deepseek-test", config.apiKey());
    }

    @Test
    void deepSeekProfileRequiresApiKey() throws Exception {
        writeConfig("""
                [[profiles]]
                name = "deepseek"
                kind = "openai"
                base_url = "https://api.deepseek.com"
                model = "deepseek-chat"
                api_key_env = "DEEPSEEK_API_KEY"
                """);
        assertThrows(ConfigException.class,
                () -> ConfigLoader.load(projectDir, "deepseek", Map.of()));
    }

    @Test
    void cliProfileOverridesDefault() throws Exception {
        writeConfig(TOML);
        Config config = ConfigLoader.load(projectDir, "company",
                Map.of("COMPANY_OLLAMA_API_KEY", "sk-test"));
        assertEquals("company", config.profileName());
        assertEquals("openai", config.kind());
        assertEquals("https://ollama.company.internal", config.baseUrl());
        assertEquals("company-review-model", config.model());
        assertEquals("sk-test", config.apiKey());
    }

    @Test
    void envProfileSelectsProfile() throws Exception {
        writeConfig(TOML);
        Config config = ConfigLoader.load(projectDir, null,
                Map.of("REVIEW_PROFILE", "company", "COMPANY_OLLAMA_API_KEY", "sk-test"));
        assertEquals("company", config.profileName());
    }

    @Test
    void missingApiKeyThrows() throws Exception {
        writeConfig(TOML);
        assertThrows(ConfigException.class,
                () -> ConfigLoader.load(projectDir, "company", Map.of()));
    }

    @Test
    void unknownProfileThrows() throws Exception {
        writeConfig(TOML);
        ConfigException e = assertThrows(ConfigException.class,
                () -> ConfigLoader.load(projectDir, "nope", Map.of()));
        assertEquals(true, e.getMessage().contains("Unknown profile"));
    }

    @Test
    void missingConfigFileThrows() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> ConfigLoader.load(projectDir, null, Map.of()));
        assertEquals(true, e.getMessage().contains("Configuration file not found"));
    }

    @Test
    void literalApiKeyFieldIsIgnored() throws Exception {
        writeConfig("""
                [[profiles]]
                name = "company"
                kind = "openai"
                base_url = "https://ollama.company.internal"
                model = "m"
                api_key = "sk-plaintext-in-file"
                api_key_env = "COMPANY_OLLAMA_API_KEY"
                """);
        Config config = ConfigLoader.load(projectDir, "company",
                Map.of("COMPANY_OLLAMA_API_KEY", "sk-from-env"));
        assertEquals("sk-from-env", config.apiKey());
    }

    @Test
    void invalidKindThrows() throws Exception {
        writeConfig("""
                [[profiles]]
                name = "bad"
                kind = "grpc"
                base_url = "http://localhost:11434"
                model = "m"
                """);
        assertThrows(ConfigException.class,
                () -> ConfigLoader.load(projectDir, "bad", Map.of()));
    }
}
