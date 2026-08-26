package org.vf.chunked;

/**
 * Estimates token counts from character counts (Q3).
 *
 * <p>The estimation is deliberately simple and deterministic:
 * {@code tokens = ceil(chars / 4)}, minimum 1 for non-empty text.</p>
 */
public final class TokenEstimator {

    public static final int CHARS_PER_TOKEN = 4;

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (int) Math.max(1, Math.ceil(text.length() / (double) CHARS_PER_TOKEN));
    }
}
