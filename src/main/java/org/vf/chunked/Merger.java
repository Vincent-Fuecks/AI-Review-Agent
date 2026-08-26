package org.vf.chunked;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.vf.chunked.ChunkReviewRunner.ChunkResult;
import org.vf.model.Finding;
import org.vf.model.Severity;

/**
 * Phase 3 — merges the chunk results into one result (AC09).
 *
 * <p>Deduplication is exact (file + line + title). Skipped files that were too
 * large for the context budget are reported as HIGH findings (Q5). Chunk
 * errors are collected separately and do not produce findings.</p>
 */
public final class Merger {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Merger() {
    }

    /**
     * A file that was skipped because it does not fit into the budget.
     */
    public record SkippedFile(String path, int tokens) {
    }

    public static JsonNode merge(List<ChunkResult> results, List<SkippedFile> skipped,
                                 Mode mode, String repoPath, int budgetTokens) {
        Map<String, Finding> findingsByKey = new LinkedHashMap<>();
        List<String> filesReviewed = new ArrayList<>();
        List<String> chunkErrors = new ArrayList<>();

        for (ChunkResult chunkResult : results) {
            filesReviewed.addAll(chunkResult.files());
            if (chunkResult.error() != null) {
                chunkErrors.add("chunk " + chunkResult.index() + ": " + chunkResult.error());
                continue;
            }
            if (chunkResult.result().findings() != null) {
                for (Finding finding : chunkResult.result().findings()) {
                    String key = key(finding.file(), finding.line(), finding.title());
                    findingsByKey.putIfAbsent(key, finding);
                }
            }
        }

        for (SkippedFile file : skipped) {
            Finding finding = new Finding(
                    Severity.HIGH,
                    file.path(),
                    null,
                    "File not reviewed: too large for the context budget",
                    "The file has an estimated size of " + file.tokens()
                            + " tokens and does not fit into the configured context budget of "
                            + budgetTokens + " tokens.",
                    "Split the file into smaller files or increase REVIEW_CONTEXT_BUDGET_TOKENS.");
            findingsByKey.putIfAbsent(key(finding.file(), finding.line(), finding.title()), finding);
        }

        List<Finding> findings = new ArrayList<>(findingsByKey.values());
        findings.sort(Comparator
                .comparingInt((Finding f) -> severityRank(f.severity()))
                .thenComparing(f -> f.file() == null ? "" : f.file())
                .thenComparingInt(f -> f.line() == null ? Integer.MAX_VALUE : f.line())
                .thenComparing(f -> f.title() == null ? "" : f.title()));

        ObjectNode merged = MAPPER.createObjectNode();
        merged.put("mode", mode.id());
        merged.put("repo", repoPath);
        ArrayNode reviewed = merged.putArray("files_reviewed");
        filesReviewed.forEach(reviewed::add);
        ArrayNode skippedNode = merged.putArray("files_skipped");
        skipped.stream().map(SkippedFile::path).forEach(skippedNode::add);
        merged.set("findings", MAPPER.valueToTree(findings));
        ArrayNode errors = merged.putArray("chunk_errors");
        chunkErrors.forEach(errors::add);
        return merged;
    }

    private static String key(String file, Integer line, String title) {
        return (file == null ? "" : file)
                + "\u0000" + (line == null ? "" : line)
                + "\u0000" + (title == null ? "" : title);
    }

    private static int severityRank(Severity severity) {
        if (severity == null) {
            return Integer.MAX_VALUE;
        }
        return switch (severity) {
            case HIGH -> 0;
            case MEDIUM -> 1;
            case LOW -> 2;
        };
    }
}
