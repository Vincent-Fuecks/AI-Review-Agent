package org.vf.chunked;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.vf.chunked.Chunker.Chunk;
import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.model.ReviewResult;
import org.vf.parser.ParseException;
import org.vf.parser.ReviewParser;
import org.vf.util.Log;
import org.vf.util.RunLog;

/**
 * Phase 2 — reviews every chunk with a single LLM call in a fresh context
 * (AC06, AC07). The model receives no tools and no skills. Each chunk review
 * is logged as a {@code context_reset} event (US-008).
 */
public final class ChunkReviewRunner {

    private final LlmClient client;
    private final RunLog runLog;

    public ChunkReviewRunner(LlmClient client) {
        this(client, null);
    }

    public ChunkReviewRunner(LlmClient client, RunLog runLog) {
        this.client = client;
        this.runLog = runLog;
    }

    public List<ChunkResult> review(List<Chunk> chunks, String systemPrompt) {
        List<ChunkResult> results = new ArrayList<>();
        for (Chunk chunk : chunks) {
            List<String> files = chunk.files().stream().map(SourceFile::path).toList();
            Log.agent("Reviewing chunk " + chunk.index() + "/" + chunks.size()
                    + " (" + chunk.files().size() + " files, fresh context)");

            String filesBlock = ChunkedPrompt.filesBlock(chunk);
            logEvent("context_reset", "review", null, chunk.index(), payload()
                    .put("reason", "chunk_review_start")
                    .put("chunk_index", chunk.index())
                    .put("files", chunk.files().size()));
            logEvent("llm_request", "review", null, chunk.index(), payload()
                    .put("messages", 2)
                    .put("estimated_chars", systemPrompt.length() + filesBlock.length()));

            ChatResponse response;
            try {
                response = client.chat(
                        List.of(
                                ChatMessage.system(systemPrompt),
                                ChatMessage.user(filesBlock)),
                        List.of());
            } catch (IOException e) {
                String error = "LLM request failed: " + e.getMessage();
                logChunkFailure(chunk.index(), error);
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                String error = "Interrupted while waiting for the LLM";
                logChunkFailure(chunk.index(), error);
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
                continue;
            }

            logEvent("model_response", "review", null, chunk.index(), payload()
                    .put("content", response.content() == null ? "" : response.content()));

            try {
                ReviewResult parsed = ReviewParser.parse(response.content());
                logEvent("final_answer", "review", null, chunk.index(), payload()
                        .put("success", true)
                        .put("findings", parsed.findings() == null ? 0 : parsed.findings().size()));
                results.add(new ChunkResult(chunk.index(), files, parsed, null));
            } catch (ParseException e) {
                String error = "Model returned invalid JSON: " + e.getMessage();
                Log.error("Chunk " + chunk.index() + ": " + error);
                logEvent("final_answer", "review", null, chunk.index(), payload()
                        .put("success", false)
                        .put("error", error));
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
            }
        }
        return results;
    }

    private void logChunkFailure(int chunk, String error) {
        logEvent("final_answer", "review", null, chunk, payload()
                .put("success", false)
                .put("error", error));
    }

    private void logEvent(String event, String phase, Integer iteration, Integer chunk, JsonNode payload) {
        if (runLog != null) {
            runLog.event(event, phase, iteration, chunk, payload);
        }
    }

    private static ObjectNode payload() {
        return new ObjectMapper().createObjectNode();
    }

    public record ChunkResult(int index, List<String> files, ReviewResult result, String error) {
    }
}
