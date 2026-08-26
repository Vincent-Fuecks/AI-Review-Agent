package org.vf.parser;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.vf.model.Finding;
import org.vf.model.ReviewResult;
import org.vf.model.Severity;

/**
 * Extracts and validates the final JSON of the model (AC13, AC14).
 * The model is never trusted blindly; every field is checked against
 * the expected Java model.
 *
 * <p>Robustness: JSON is searched in markdown fences and in the raw output,
 * trailing commas are repaired as a fallback, and the {@code line} field also
 * accepts a numeric string.</p>
 */
public final class ReviewParser {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern FENCED_JSON = Pattern.compile(
            "```(?:json)?\\s*(\\{.*?\\})\\s*```", Pattern.DOTALL);

    private ReviewParser() {
    }

    public static ReviewResult parse(String modelOutput) throws ParseException {
        if (modelOutput == null || modelOutput.isBlank()) {
            throw new ParseException("Model output is empty");
        }

        ParseException lastValidationError = null;
        ParseException lastSyntaxError = null;
        for (String candidate : candidates(modelOutput)) {
            try {
                return validate(MAPPER.readTree(candidate));
            } catch (IOException syntaxError) {
                // Try a minimal repair of the most common mistake: trailing commas.
                try {
                    return validate(MAPPER.readTree(repairTrailingCommas(candidate)));
                } catch (IOException repairedSyntaxError) {
                    lastSyntaxError = new ParseException(
                            "Model returned invalid JSON: " + repairedSyntaxError.getMessage());
                } catch (ParseException repairedValidationError) {
                    if (lastValidationError == null) {
                        lastValidationError = repairedValidationError;
                    }
                }
            } catch (ParseException validationError) {
                if (lastValidationError == null) {
                    lastValidationError = validationError;
                }
            }
        }
        if (lastValidationError != null) {
            throw lastValidationError;
        }
        if (lastSyntaxError != null) {
            throw lastSyntaxError;
        }
        throw new ParseException("No JSON object found in model output");
    }

    private static List<String> candidates(String output) {
        List<String> candidates = new ArrayList<>();

        // 1) JSON inside markdown fences
        Matcher matcher = FENCED_JSON.matcher(output);
        while (matcher.find()) {
            candidates.add(matcher.group(1));
        }

        // 2) the text between the first '{' and the last '}', plus every later
        // '{' as an alternative start — tolerates multiple JSON-ish objects
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start >= 0 && end >= start) {
            candidates.add(output.substring(start, end + 1));
            for (int i = output.indexOf('{', start + 1); i >= 0 && i < end;
                    i = output.indexOf('{', i + 1)) {
                candidates.add(output.substring(i, end + 1));
            }
        }
        return candidates;
    }

    private static String repairTrailingCommas(String json) {
        return json.replaceAll(",\\s*([}\\]])", "$1");
    }

    private static ReviewResult validate(JsonNode root) throws ParseException {
        if (!root.isObject()) {
            throw new ParseException("Model returned JSON that is not an object");
        }

        JsonNode findingsNode = root.get("findings");
        if (findingsNode == null || !findingsNode.isArray()) {
            throw new ParseException("Field 'findings' is missing or not an array");
        }

        List<Finding> findings = new ArrayList<>();
        for (JsonNode item : findingsNode) {
            findings.add(parseFinding(item));
        }
        return new ReviewResult(findings, null, null);
    }

    private static Finding parseFinding(JsonNode item) throws ParseException {
        if (!item.isObject()) {
            throw new ParseException("Each finding must be an object");
        }

        String severityText = requiredText(item, "severity");
        Severity severity;
        try {
            severity = Severity.valueOf(severityText.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ParseException("Invalid severity '" + severityText
                    + "' (allowed: HIGH, MEDIUM, LOW)");
        }

        String file = requiredText(item, "file");
        String title = requiredText(item, "title");
        String description = requiredText(item, "description");
        String recommendation = requiredText(item, "recommendation");

        Integer line = null;
        JsonNode lineNode = item.get("line");
        if (lineNode != null && !lineNode.isNull()) {
            line = parseInt(lineNode);
            if (line < 0) {
                throw new ParseException("Field 'line' must be >= 0");
            }
        }

        return new Finding(severity, file, line, title, description, recommendation);
    }

    private static int parseInt(JsonNode lineNode) throws ParseException {
        if (lineNode.isInt()) {
            return lineNode.asInt();
        }
        if (lineNode.isTextual()) {
            try {
                return Integer.parseInt(lineNode.asText().trim());
            } catch (NumberFormatException e) {
                throw new ParseException("Field 'line' must be an integer, got: "
                        + lineNode.asText());
            }
        }
        throw new ParseException("Field 'line' must be an integer");
    }

    private static String requiredText(JsonNode item, String field) throws ParseException {
        JsonNode node = item.get(field);
        if (node == null || node.isNull() || !node.isTextual() || node.asText().isBlank()) {
            throw new ParseException("Field '" + field + "' is missing or empty in a finding");
        }
        return node.asText();
    }
}
