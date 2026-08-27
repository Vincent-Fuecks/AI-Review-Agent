package org.vf.chunked;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.vf.chunked.Chunker.Chunk;
import org.vf.chunked.ChunkReviewRunner.ChunkResult;
import org.vf.chunked.Merger.SkippedFile;
import org.vf.llm.LlmClient;
import org.vf.model.Finding;
import org.vf.model.ReviewResult;
import org.vf.util.Log;

/**
 * Orchestrates the three US-002 phases. Each phase is a separate, independently
 * callable step; every phase starts with a fresh context (Q2).
 *
 * <ul>
 *   <li>aggregate — collects matching files and stores them (aggregation.json)</li>
 *   <li>review — chunks the stored files and reviews each chunk in a fresh
 *       LLM context (chunks/plan.json, chunks/chunk-NNN.json)</li>
 *   <li>merge — combines the chunk results into one result (merged.json)</li>
 * </ul>
 */
public final class ChunkedReviewPipeline {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ChunkedReviewPipeline() {
    }

    /**
     * Phase 1 — aggregation (AC01, AC02).
     */
    public static JsonNode aggregate(Path repoPath, Mode mode, Path aggregationFile)
            throws IOException {
        List<SourceFile> files = Aggregator.aggregate(repoPath, mode);
        Files.createDirectories(aggregationFile.getParent());

        ObjectNode root = MAPPER.createObjectNode();
        root.put("mode", mode.id());
        root.put("repo", repoPath.toString());
        root.set("files", MAPPER.valueToTree(files));
        write(root, aggregationFile);
        Log.info("Aggregation: " + files.size() + " files -> " + aggregationFile);
        return root;
    }

    /**
     * Phase 2 — budgeted chunk reviews, one fresh LLM context per chunk
     * (AC04-AC08).
     */
    public static ReviewRun review(Path aggregationFile, Mode mode, Path chunksDir,
                                   int budgetTokens, LlmClient client, Path projectDir)
            throws IOException {
        return review(aggregationFile, mode, chunksDir, budgetTokens, client, projectDir, null);
    }

    public static ReviewRun review(Path aggregationFile, Mode mode, Path chunksDir,
                                   int budgetTokens, LlmClient client, Path projectDir,
                                   org.vf.util.RunLog runLog)
            throws IOException {
        JsonNode aggregation = MAPPER.readTree(aggregationFile.toFile());
        List<SourceFile> files = new ArrayList<>();
        for (JsonNode node : aggregation.get("files")) {
            files.add(new SourceFile(node.get("path").asText(), node.get("content").asText()));
        }

        Files.createDirectories(chunksDir);
        if (files.isEmpty()) {
            // Q8: no matching files -> empty result
            ObjectNode plan = MAPPER.createObjectNode();
            plan.put("mode", mode.id());
            plan.set("chunks", MAPPER.createArrayNode());
            plan.set("skipped", MAPPER.createArrayNode());
            write(plan, chunksDir.resolve("plan.json"));
            Log.info("Review: no files found for mode " + mode.id());
            return new ReviewRun(files, List.of(), List.of());
        }

        String modeDoc = Files.readString(projectDir.resolve("docs").resolve(mode.docFileName()));
        String systemPrompt = ChunkedPrompt.system(modeDoc);
        int overheadTokens = TokenEstimator.estimate(systemPrompt);
        Chunker.ChunkPlan plan = Chunker.chunk(files, budgetTokens, overheadTokens);

        writePlan(chunksDir, mode, plan);
        Log.info("Review: " + files.size() + " files, " + plan.chunks().size() + " chunks, "
                + plan.skipped().size() + " skipped (budget " + budgetTokens + " tokens, overhead "
                + overheadTokens + " tokens)");

        List<ChunkResult> results = new ChunkReviewRunner(client, runLog).review(plan.chunks(), systemPrompt);
        for (ChunkResult result : results) {
            ObjectNode chunkJson = MAPPER.createObjectNode();
            chunkJson.put("index", result.index());
            chunkJson.set("files", MAPPER.valueToTree(result.files()));
            chunkJson.set("findings", MAPPER.valueToTree(
                    result.result().findings() == null ? List.of() : result.result().findings()));
            chunkJson.put("error", result.error());
            write(chunkJson, chunksDir.resolve(String.format("chunk-%03d.json", result.index())));
        }
        return new ReviewRun(files, plan.skipped(), results);
    }

    public record ReviewRun(List<SourceFile> files, List<SourceFile> skipped,
                            List<ChunkResult> results) {
    }

    /**
     * Phase 3 — merge the chunk results into one result (AC09, AC10).
     */
    public static JsonNode merge(Path chunksDir, Mode mode, String repoPath,
                                 int budgetTokens, Path mergedFile) throws IOException {
        JsonNode plan = MAPPER.readTree(chunksDir.resolve("plan.json").toFile());

        List<SkippedFile> skipped = new ArrayList<>();
        for (JsonNode node : plan.get("skipped")) {
            skipped.add(new SkippedFile(node.get("path").asText(), node.get("tokens").asInt()));
        }

        List<ChunkResult> results = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(chunksDir, "chunk-*.json")) {
            for (Path chunkFile : stream) {
                JsonNode node = MAPPER.readTree(chunkFile.toFile());
                int index = node.get("index").asInt();
                List<String> chunkFiles = new ArrayList<>();
                node.get("files").forEach(f -> chunkFiles.add(f.asText()));
                List<Finding> findings = new ArrayList<>();
                for (JsonNode finding : node.get("findings")) {
                    findings.add(MAPPER.treeToValue(finding, Finding.class));
                }
                String error = node.has("error") && !node.get("error").isNull()
                        ? node.get("error").asText() : null;
                results.add(new ChunkResult(index, chunkFiles,
                        new ReviewResult(findings, null, error), error));
            }
        }

        JsonNode merged = Merger.merge(results, skipped, mode, repoPath, budgetTokens);
        Files.createDirectories(mergedFile.getParent());
        write(merged, mergedFile);
        Log.info("Merge: " + merged.get("findings").size() + " findings -> " + mergedFile);
        return merged;
    }

    private static void writePlan(Path chunksDir, Mode mode, Chunker.ChunkPlan plan)
            throws IOException {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("mode", mode.id());
        ArrayNode chunks = root.putArray("chunks");
        for (Chunk chunk : plan.chunks()) {
            ObjectNode chunkNode = chunks.addObject();
            chunkNode.put("index", chunk.index());
            ArrayNode files = chunkNode.putArray("files");
            chunk.files().forEach(file -> files.add(file.path()));
        }
        ArrayNode skipped = root.putArray("skipped");
        for (SourceFile file : plan.skipped()) {
            ObjectNode skippedNode = skipped.addObject();
            skippedNode.put("path", file.path());
            skippedNode.put("tokens", TokenEstimator.estimate(file.content()));
        }
        write(root, chunksDir.resolve("plan.json"));
    }

    private static void write(JsonNode node, Path file) throws IOException {
        Files.createDirectories(file.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), node);
    }
}
