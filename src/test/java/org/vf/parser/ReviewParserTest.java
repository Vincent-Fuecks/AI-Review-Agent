package org.vf.parser;

import org.junit.jupiter.api.Test;

import org.vf.model.ReviewResult;
import org.vf.model.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewParserTest {

    private static final String VALID_FINDING = """
            {
              "findings": [
                {
                  "severity": "HIGH",
                  "file": "src/main/java/A.java",
                  "line": 42,
                  "title": "Possible NPE",
                  "description": "The value can be null.",
                  "recommendation": "Validate before use."
                }
              ]
            }
            """;

    @Test
    void parsesValidFindings() throws Exception {
        ReviewResult result = ReviewParser.parse(VALID_FINDING);
        assertEquals(1, result.findings().size());
        assertEquals(Severity.HIGH, result.findings().get(0).severity());
        assertEquals(42, result.findings().get(0).line());
        assertNull(result.error());
    }

    @Test
    void parsesEmptyFindings() throws Exception {
        ReviewResult result = ReviewParser.parse("{\"findings\":[]}");
        assertEquals(0, result.findings().size());
    }

    @Test
    void acceptsMissingLine() throws Exception {
        String json = """
                {"findings":[{"severity":"LOW","file":"f","title":"t",
                "description":"d","recommendation":"r"}]}
                """;
        ReviewResult result = ReviewParser.parse(json);
        assertEquals(1, result.findings().size());
        assertNull(result.findings().get(0).line());
    }

    @Test
    void extractsJsonFromMarkdownFence() throws Exception {
        ReviewResult result = ReviewParser.parse("```json\n{\"findings\":[]}\n```");
        assertEquals(0, result.findings().size());
    }

    @Test
    void extractsJsonSurroundedByText() throws Exception {
        ReviewResult result = ReviewParser.parse("Here is the result: {\"findings\":[]} done");
        assertEquals(0, result.findings().size());
    }

    @Test
    void rejectsInvalidSeverity() {
        String json = """
                {"findings":[{"severity":"CRITICAL","file":"f","title":"t",
                "description":"d","recommendation":"r"}]}
                """;
        ParseException e = assertThrows(ParseException.class, () -> ReviewParser.parse(json));
        assertTrue(e.getMessage().contains("Invalid severity"));
    }

    @Test
    void rejectsMissingFindings() {
        ParseException e = assertThrows(ParseException.class, () -> ReviewParser.parse("{\"foo\":1}"));
        assertTrue(e.getMessage().contains("findings"));
    }

    @Test
    void rejectsNonJsonText() {
        assertThrows(ParseException.class, () -> ReviewParser.parse("I am sorry, I cannot do that."));
    }

    @Test
    void rejectsEmptyOutput() {
        assertThrows(ParseException.class, () -> ReviewParser.parse("   "));
    }

    @Test
    void acceptsLineAsNumericString() throws Exception {
        String json = """
                {"findings":[{"severity":"LOW","file":"f","line":"42",
                "title":"t","description":"d","recommendation":"r"}]}
                """;
        ReviewResult result = ReviewParser.parse(json);
        assertEquals(42, result.findings().get(0).line());
    }

    @Test
    void repairsTrailingCommas() throws Exception {
        String json = """
                {"findings":[{"severity":"HIGH","file":"f","line":1,"title":"t",
                "description":"d","recommendation":"r",},],}
                """;
        ReviewResult result = ReviewParser.parse(json);
        assertEquals(1, result.findings().size());
    }

    @Test
    void extractsValidJsonWhenMultipleObjectsPresent() throws Exception {
        String output = "Here is a sample: {\"foo\":1} and the result: {\"findings\":[]} done";
        ReviewResult result = ReviewParser.parse(output);
        assertEquals(0, result.findings().size());
    }
}
