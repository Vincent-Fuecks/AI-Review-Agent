package org.vf.chunked;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkerTest {

    private static SourceFile file(String path, int chars) {
        return new SourceFile(path, "x".repeat(chars));
    }

    @Test
    void bundlesFilesIntoSingleChunkWhenTheyFit() {
        List<SourceFile> files = List.of(file("a.java", 100), file("b.java", 100));
        Chunker.ChunkPlan plan = Chunker.chunk(files, 1000, 0);
        assertEquals(1, plan.chunks().size());
        assertEquals(2, plan.chunks().get(0).files().size());
        assertTrue(plan.skipped().isEmpty());
    }

    @Test
    void tooLongFileStartsNewChunk() {
        // capacity = 100 tokens = 400 chars
        List<SourceFile> files = List.of(file("a.java", 300), file("b.java", 200));
        Chunker.ChunkPlan plan = Chunker.chunk(files, 100, 0);
        assertEquals(2, plan.chunks().size());
        assertEquals(1, plan.chunks().get(0).files().size());
        assertEquals(1, plan.chunks().get(1).files().size());
        assertTrue(plan.skipped().isEmpty());
    }

    @Test
    void oversizedFileIsSkipped() {
        // capacity = 100 tokens = 400 chars; file is 500 chars = 125 tokens
        List<SourceFile> files = List.of(file("big.java", 500), file("small.java", 100));
        Chunker.ChunkPlan plan = Chunker.chunk(files, 100, 0);
        assertEquals(1, plan.chunks().size());
        assertEquals(1, plan.skipped().size());
        assertEquals("big.java", plan.skipped().get(0).path());
    }

    @Test
    void overheadIsSubtractedFromBudget() {
        // budget 100, overhead 60 -> capacity 40 tokens = 160 chars
        List<SourceFile> files = List.of(file("a.java", 100), file("b.java", 100));
        Chunker.ChunkPlan plan = Chunker.chunk(files, 100, 60);
        assertEquals(2, plan.chunks().size());
    }

    @Test
    void rejectsBudgetNotLargerThanOverhead() {
        assertThrows(IllegalArgumentException.class,
                () -> Chunker.chunk(List.of(file("a.java", 10)), 10, 10));
    }

    @Test
    void emptyFileListProducesNoChunks() {
        Chunker.ChunkPlan plan = Chunker.chunk(List.of(), 100, 0);
        assertTrue(plan.chunks().isEmpty());
        assertTrue(plan.skipped().isEmpty());
    }
}
