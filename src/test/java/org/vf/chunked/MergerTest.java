package org.vf.chunked;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;

import java.util.List;

import org.vf.chunked.ChunkReviewRunner.ChunkResult;
import org.vf.chunked.Merger.SkippedFile;
import org.vf.model.Finding;
import org.vf.model.ReviewResult;
import org.vf.model.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MergerTest {

    private static Finding finding(Severity severity, String file, Integer line, String title) {
        return new Finding(severity, file, line, title, "d", "r");
    }

    private static ChunkResult result(int index, String file, Finding... findings) {
        return new ChunkResult(index, List.of(file),
                new ReviewResult(List.of(findings), null, null), null);
    }

    @Test
    void mergesAndSortsFindingsBySeverity() {
        List<ChunkResult> results = List.of(
                result(1, "a.java", finding(Severity.LOW, "a.java", 1, "low")),
                result(2, "b.java", finding(Severity.HIGH, "b.java", 2, "high")),
                result(3, "c.java", finding(Severity.MEDIUM, "c.java", 3, "medium")));

        JsonNode merged = Merger.merge(results, List.of(), Mode.JAVA, "/repo", 8000);

        assertEquals(3, merged.get("findings").size());
        assertEquals("HIGH", merged.get("findings").get(0).get("severity").asText());
        assertEquals("MEDIUM", merged.get("findings").get(1).get("severity").asText());
        assertEquals("LOW", merged.get("findings").get(2).get("severity").asText());
        assertEquals(3, merged.get("files_reviewed").size());
    }

    @Test
    void deduplicatesExactFileLineTitle() {
        Finding duplicate = finding(Severity.HIGH, "a.java", 1, "same");
        List<ChunkResult> results = List.of(
                result(1, "a.java", duplicate),
                result(2, "a.java", duplicate));

        JsonNode merged = Merger.merge(results, List.of(), Mode.JAVA, "/repo", 8000);
        assertEquals(1, merged.get("findings").size());
    }

    @Test
    void skippedFilesBecomeHighFindings() {
        List<SkippedFile> skipped = List.of(new SkippedFile("big.java", 12000));
        JsonNode merged = Merger.merge(List.of(), skipped, Mode.JAVA, "/repo", 8000);

        assertEquals(1, merged.get("findings").size());
        assertEquals("HIGH", merged.get("findings").get(0).get("severity").asText());
        assertTrue(merged.get("findings").get(0).get("title").asText().contains("too large"));
        assertEquals(1, merged.get("files_skipped").size());
    }

    @Test
    void chunkErrorsAreCollectedSeparately() {
        List<ChunkResult> results = List.of(
                new ChunkResult(1, List.of("a.java"),
                        new ReviewResult(List.of(), false, "Invalid JSON: oops"), "Invalid JSON: oops"),
                result(2, "b.java", finding(Severity.HIGH, "b.java", 1, "ok")));

        JsonNode merged = Merger.merge(results, List.of(), Mode.JAVA, "/repo", 8000);

        assertEquals(1, merged.get("chunk_errors").size());
        assertEquals(1, merged.get("findings").size());
        assertTrue(merged.get("chunk_errors").get(0).asText().contains("Invalid JSON"));
    }
}
