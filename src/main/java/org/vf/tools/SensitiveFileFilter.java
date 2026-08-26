package org.vf.tools;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Blocks access to files that may contain secrets (US-003 AC08, Q5).
 * The review model must never receive API keys or credentials.
 */
public final class SensitiveFileFilter {

    private static final Set<String> SENSITIVE_NAMES = Set.of(
            ".env", "review-agent.toml", "reasonix.toml", "id_rsa", "id_ed25519");

    private static final Set<String> SENSITIVE_SUFFIXES = Set.of(
            ".pem", ".key", ".p12", ".pfx", ".keystore", ".jks", ".secret");

    private SensitiveFileFilter() {
    }

    public static boolean isSensitive(Path file) {
        String name = file.getFileName().toString();
        if (SENSITIVE_NAMES.contains(name)) {
            return true;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return SENSITIVE_SUFFIXES.stream().anyMatch(lower::endsWith);
    }
}
