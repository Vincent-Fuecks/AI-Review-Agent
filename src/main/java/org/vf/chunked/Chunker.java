package org.vf.chunked;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 preparation — bundles files into chunks that fit into the
 * configured token budget (AC04, AC05).
 *
 * <p>Rules (Q5): files are never split. A file that does not fit into the
 * current chunk starts a new chunk. A file that does not fit even into an
 * empty chunk is skipped and reported in the result with highest priority.</p>
 */
public final class Chunker {

    private Chunker() {
    }

    public static ChunkPlan chunk(List<SourceFile> files, int budgetTokens, int overheadTokens) {
        if (budgetTokens <= overheadTokens) {
            throw new IllegalArgumentException(
                    "Context budget (" + budgetTokens + " tokens) must be larger than the "
                            + "fixed prompt overhead (" + overheadTokens + " tokens). "
                            + "Increase REVIEW_CONTEXT_BUDGET_TOKENS.");
        }

        int capacity = budgetTokens - overheadTokens;
        List<Chunk> chunks = new ArrayList<>();
        List<SourceFile> skipped = new ArrayList<>();

        List<SourceFile> current = new ArrayList<>();
        int currentTokens = 0;

        for (SourceFile file : files) {
            int fileTokens = TokenEstimator.estimate(file.content());
            if (fileTokens > capacity) {
                skipped.add(file);
                continue;
            }
            if (!current.isEmpty() && currentTokens + fileTokens > capacity) {
                chunks.add(new Chunk(chunks.size() + 1, List.copyOf(current)));
                current = new ArrayList<>();
                currentTokens = 0;
            }
            current.add(file);
            currentTokens += fileTokens;
        }

        if (!current.isEmpty()) {
            chunks.add(new Chunk(chunks.size() + 1, List.copyOf(current)));
        }
        return new ChunkPlan(chunks, skipped);
    }

    public record Chunk(int index, List<SourceFile> files) {
    }

    public record ChunkPlan(List<Chunk> chunks, List<SourceFile> skipped) {
    }
}
