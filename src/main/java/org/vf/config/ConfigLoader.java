package org.vf.config;

import org.tomlj.Toml;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.vf.util.Log;

/**
 * Loads review-agent.toml — the single source of configuration (Q1).
 * API keys are never read from the file; they are resolved from the
 * environment via the referenced {@code api_key_env} variable.
 */
public final class ConfigLoader {

    public static final String CONFIG_FILE = "review-agent.toml";

    private ConfigLoader() {
    }

    public static Config load(Path projectDir, String cliProfile) {
        return load(projectDir, cliProfile, EnvLoader.load(projectDir));
    }

    static Config load(Path projectDir, String cliProfile, Map<String, String> env) {
        Path file = projectDir.resolve(CONFIG_FILE);
        if (!java.nio.file.Files.isRegularFile(file)) {
            throw new ConfigException("Configuration file not found: " + file
                    + ". Create it with the [[profiles]] section.");
        }

        TomlParseResult toml;
        try {
            toml = Toml.parse(file);
        } catch (IOException e) {
            throw new ConfigException("Failed to read configuration file: " + file + " (" + e.getMessage() + ")");
        }
        if (toml.hasErrors()) {
            throw new ConfigException("Invalid configuration file " + file + ": " + toml.errors());
        }

        List<Profile> profiles = readProfiles(toml);
        if (profiles.isEmpty()) {
            throw new ConfigException("Configuration file " + file + " defines no [[profiles]].");
        }

        String profileName = cliProfile != null && !cliProfile.isBlank()
                ? cliProfile.trim()
                : env.getOrDefault("REVIEW_PROFILE", "local").trim();

        Profile profile = profiles.stream()
                .filter(p -> p.name().equals(profileName))
                .findFirst()
                .orElseThrow(() -> new ConfigException("Unknown profile '" + profileName
                        + "'. Available profiles: "
                        + profiles.stream().map(Profile::name).toList()));

        String apiKey = null;
        if (profile.apiKeyEnv() != null && !profile.apiKeyEnv().isBlank()) {
            apiKey = env.get(profile.apiKeyEnv());
            if (apiKey == null || apiKey.isBlank()) {
                throw new ConfigException("Profile '" + profile.name()
                        + "' requires the environment variable " + profile.apiKeyEnv()
                        + " to be set (API key).");
            }
            apiKey = apiKey.trim();
        }

        return new Config(
                profile.name(),
                profile.kind(),
                profile.baseUrl(),
                profile.model(),
                apiKey,
                profile.apiKeyEnv(),
                stringValue(toml, "base_branch", Config.DEFAULT_BASE_BRANCH),
                intValue(toml, "max_agent_iterations", Config.DEFAULT_MAX_AGENT_ITERATIONS),
                intValue(toml, "max_json_retries", Config.DEFAULT_MAX_JSON_RETRIES),
                intValue(toml, "max_repeated_tool_calls", Config.DEFAULT_MAX_REPEATED_TOOL_CALLS),
                intValue(toml, "max_consecutive_tool_errors", Config.DEFAULT_MAX_CONSECUTIVE_TOOL_ERRORS),
                intValue(toml, "search_max_hits", Config.DEFAULT_SEARCH_MAX_HITS),
                intValue(toml, "review_context_budget_tokens", Config.DEFAULT_REVIEW_CONTEXT_BUDGET_TOKENS),
                doubleValue(toml, "review_temperature", Config.DEFAULT_REVIEW_TEMPERATURE),
                Path.of(stringValue(toml, "results_dir", Config.DEFAULT_RESULTS_DIR)));
    }

    private static List<Profile> readProfiles(TomlParseResult toml) {
        List<Profile> profiles = new ArrayList<>();
        org.tomlj.TomlArray array = toml.getArray("profiles");
        if (array == null) {
            return profiles;
        }
        for (int i = 0; i < array.size(); i++) {
            Object element = array.get(i);
            if (!(element instanceof TomlTable table)) {
                throw new ConfigException("Each entry in [[profiles]] must be a TOML table.");
            }
            String name = table.getString("name");
            String kind = table.getString("kind") == null
                    ? "ollama" : table.getString("kind").toLowerCase(Locale.ROOT);
            String baseUrl = table.getString("base_url");
            String model = table.getString("model");
            String apiKeyEnv = table.getString("api_key_env");

            if (name == null || name.isBlank()) {
                throw new ConfigException("Each profile needs a 'name'.");
            }
            if (!kind.equals("ollama") && !kind.equals("openai")) {
                throw new ConfigException("Profile '" + name + "' has invalid kind '" + kind
                        + "' (allowed: ollama, openai).");
            }
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new ConfigException("Profile '" + name + "' needs a 'base_url'.");
            }
            if (model == null || model.isBlank()) {
                throw new ConfigException("Profile '" + name + "' needs a 'model'.");
            }

            // Q9: warn about fields that are not used
            if (table.keySet().contains("api_key") || table.keySet().contains("apiKey")) {
                Log.warn("Profile '" + name + "' contains an unused 'api_key' field. "
                        + "API keys are only read from the environment via 'api_key_env'.");
            }

            profiles.add(new Profile(name.trim(), kind, baseUrl.trim(), model.trim(),
                    apiKeyEnv == null || apiKeyEnv.isBlank() ? null : apiKeyEnv.trim()));
        }
        return profiles;
    }

    private static int intValue(TomlParseResult toml, String key, int defaultValue) {
        Long value = toml.getLong(key);
        return value == null ? defaultValue : value.intValue();
    }

    private static double doubleValue(TomlParseResult toml, String key, double defaultValue) {
        Double value = toml.getDouble(key);
        return value == null ? defaultValue : value;
    }

    private static String stringValue(TomlParseResult toml, String key, String defaultValue) {
        String value = toml.getString(key);
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }
}
