package org.vf.tools;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Line-based Java source helper (US-009): extracts a single method body with a
 * string/comment-aware scanner, so braces inside strings or comments do not
 * break the extraction. No AST library is used.
 */
final class JavaSource {

    private JavaSource() {
    }

    /**
     * Extracts the first method whose declaration contains {@code methodName}.
     *
     * @return the method text (signature line through the matching closing
     *         brace) or {@code null} when no such method declaration exists
     */
    static String extractMethod(String source, String methodName) {
        if (source == null || methodName == null || methodName.isBlank()) {
            return null;
        }
        Pattern declaration = Pattern.compile("\\b" + Pattern.quote(methodName) + "\\s*\\(");
        String[] lines = source.split("\\R", -1);

        int lineStart = 0;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                lineStart += line.length() + 1;
                continue;
            }
            Matcher matcher = declaration.matcher(line);
            if (!matcher.find()) {
                lineStart += line.length() + 1;
                continue;
            }
            // A declaration is never a member access like `cart.calculateTotal()`.
            int before = matcher.start() - 1;
            if (before >= 0) {
                char c = line.charAt(before);
                if (c == '.' || Character.isJavaIdentifierPart(c)) {
                    lineStart += line.length() + 1;
                    continue;
                }
            }
            int methodStart = lineStart;
            String extracted = extractBalanced(source, methodStart, matcher.start());
            if (extracted != null) {
                return extracted;
            }
            lineStart += line.length() + 1;
        }
        return null;
    }

    /**
     * Starting at {@code methodStart + matchOffset}, finds the first opening
     * brace (ignoring strings/comments) and returns everything from
     * {@code methodStart} through the matching closing brace.
     */
    private static String extractBalanced(String source, int methodStart, int matchOffset) {
        int index = methodStart + matchOffset;
        // scan from the method name to the opening brace
        int brace = -1;
        int i = index;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inChar = false;
        for (; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '\'') {
                inChar = true;
                continue;
            }
            if (c == ';') {
                return null; // statement, not a declaration
            }
            if (c == '{') {
                brace = i;
                break;
            }
        }
        if (brace < 0) {
            return null;
        }

        // balanced brace scan from the opening brace
        int depth = 0;
        inLineComment = false;
        inBlockComment = false;
        inString = false;
        inChar = false;
        for (i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '\'') {
                inChar = true;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(methodStart, i + 1);
                }
            }
        }
        return null;
    }
}
