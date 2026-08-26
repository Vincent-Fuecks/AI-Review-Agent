package org.vf.parser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.vf.model.Finding;
import org.vf.model.ReviewResult;
import org.vf.model.Severity;

/**
 * Extracts and validates the final JSON of the model (AC13, AC14).
 * The model is never trusted blindly; every field is checked against
 * the expected Java model.
 */
public final class ReviewParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ReviewParser() {
    }

    public static ReviewResult parse(String modelOutput) throws ParseException {
        if (modelOutput == null || modelOutput.isBlank()) {
            throw new ParseException("Model output is empty");
        }
        String json = extractJson(modelOutput);

        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw new ParseException("Model returned invalid JSON: " + e.getMessage());
        }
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
            if (!lineNode.isInt()) {
                throw new ParseException("Field 'line' must be an integer");
            }
            line = lineNode.asInt();
            if (line < 0) {
                throw new ParseException("Field 'line' must be >= 0");
            }
        }

        return new Finding(severity, file, line, title, description, recommendation);
    }

    private static String requiredText(JsonNode item, String field) throws ParseException {
        JsonNode node = item.get(field);
        if (node == null || node.isNull() || !node.isTextual() || node.asText().isBlank()) {
            throw new ParseException("Field '" + field + "' is missing or empty in a finding");
        }
        return node.asText();
    }

    static String extractJson(String output) throws ParseException {
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start == -1 || end == -1 || end < start) {
            throw new ParseException("No JSON object found in model output");
        }
        return output.substring(start, end + 1);
    }
}
