package org.vf.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads environment variables. A local gitignored {@code .env} file is read
 * additionally; real OS environment variables always win (Q4/Q6).
 */
public final class EnvLoader {

    private EnvLoader() {
    }

    public static Map<String, String> load(Path projectDir) {
        return load(projectDir, System.getenv());
    }

    static Map<String, String> load(Path projectDir, Map<String, String> baseEnv) {
        Map<String, String> env = new HashMap<>(baseEnv);
        Path envFile = projectDir.resolve(".env");
        if (!Files.isRegularFile(envFile)) {
            return env;
        }
        try {
            for (String line : Files.readAllLines(envFile)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int separator = trimmed.indexOf('=');
                if (separator <= 0) {
                    continue;
                }
                String key = trimmed.substring(0, separator).trim();
                String value = trimmed.substring(separator + 1).trim();
                if (value.length() >= 2
                        && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                env.putIfAbsent(key, value); // OS environment wins
            }
        } catch (IOException e) {
            throw new ConfigException("Failed to read .env file: " + envFile + " (" + e.getMessage() + ")");
        }
        return env;
    }
}
