package org.vf.util;

import java.util.regex.Pattern;

/**
 * Redacts secret-looking values from text before it is sent to the model
 * (US-003 AC10 / Q5). Never log or forward API keys.
 */
public final class SecretRedactor {

    private static final Pattern API_KEY = Pattern.compile("(?i)\\bsk-[a-z0-9_\\-]{8,}\\b");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)\\bBearer\\s+[a-z0-9._\\-]{8,}\\b");

    private SecretRedactor() {
    }

    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String redacted = API_KEY.matcher(text).replaceAll("***REDACTED***");
        return BEARER_TOKEN.matcher(redacted).replaceAll("Bearer ***REDACTED***");
    }
}
