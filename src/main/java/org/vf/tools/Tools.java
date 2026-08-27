package org.vf.tools;

/**
 * Small output helpers shared by the review tools (US-009 AC10).
 */
final class Tools {

    private Tools() {
    }

    /** Caps a text at {@code maxChars} characters with a truncation marker. */
    static String cap(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars)
                + "\n... [truncated, total " + text.length() + " chars]";
    }
}
