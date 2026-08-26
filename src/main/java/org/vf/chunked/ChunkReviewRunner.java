package org.vf.chunked;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.vf.chunked.Chunker.Chunk;
import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.model.ReviewResult;
import org.vf.parser.ParseException;
import org.vf.parser.ReviewParser;
import org.vf.util.Log;

/**
 * Phase 2 — reviews every chunk with a single LLM call in a fresh context
 * (AC06, AC07). The model receives no tools and no skills.
 */
public final class ChunkReviewRunner {

    private final LlmClient client;

    public ChunkReviewRunner(LlmClient client) {
        this.client = client;
    }

    public List<ChunkResult> review(List<Chunk> chunks, String systemPrompt) {
        List<ChunkResult> results = new ArrayList<>();
        for (Chunk chunk : chunks) {
            List<String> files = chunk.files().stream().map(SourceFile::path).toList();
            Log.agent("Reviewing chunk " + chunk.index() + "/" + chunks.size()
                    + " (" + chunk.files().size() + " files, fresh context)");

            ChatResponse response;
            try {
                response = client.chat(
                        List.of(
                                ChatMessage.system(systemPrompt),
                                ChatMessage.user(ChunkedPrompt.filesBlock(chunk))),
                        List.of());
            } catch (IOException e) {
                String error = "LLM request failed: " + e.getMessage();
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                String error = "Interrupted while waiting for the LLM";
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
                continue;
            }

            try {
                ReviewResult parsed = ReviewParser.parse(response.content());
                results.add(new ChunkResult(chunk.index(), files, parsed, null));
            } catch (ParseException e) {
                String error = "Model returned invalid JSON: " + e.getMessage();
                Log.error("Chunk " + chunk.index() + ": " + error);
                results.add(new ChunkResult(chunk.index(), files,
                        new ReviewResult(List.of(), false, error), error));
            }
        }
        return results;
    }

    public record ChunkResult(int index, List<String> files, ReviewResult result, String error) {
    }
}
