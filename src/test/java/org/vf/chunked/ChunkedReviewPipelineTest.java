package org.vf.chunked;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.tools.Tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkedReviewPipelineTest {

    private static class EmptyFindingsClient implements LlmClient {
        int calls = 0;

        @Override
        public ChatResponse chat(List<ChatMessage> messages, List<Tool> tools) {
            calls++;
            return new ChatResponse("{\"findings\":[]}", List.of(), "stop");
        }
    }

    @Test
    void runsAllPhasesAndWritesFiles(@TempDir Path projectDir, @TempDir Path repo) throws Exception {
        Files.createDirectories(projectDir.resolve("docs"));
        Files.writeString(projectDir.resolve("docs/JAVA.md"), "Java knowledge");
        Files.writeString(repo.resolve("A.java"), "class A {}");
        Files.writeString(repo.resolve("B.java"), "class B {}");

        Path modeDir = projectDir.resolve("results/java");

        JsonNode aggregation = ChunkedReviewPipeline.aggregate(
                repo, Mode.JAVA, modeDir.resolve("aggregation.json"));
        assertEquals(2, aggregation.get("files").size());
        assertTrue(Files.exists(modeDir.resolve("aggregation.json")));

        EmptyFindingsClient client = new EmptyFindingsClient();
        ChunkedReviewPipeline.ReviewRun reviewRun = ChunkedReviewPipeline.review(
                modeDir.resolve("aggregation.json"), Mode.JAVA,
                modeDir.resolve("chunks"), 8000, client, projectDir);

        assertEquals(1, reviewRun.results().size());
        assertTrue(Files.exists(modeDir.resolve("chunks/plan.json")));
        assertTrue(Files.exists(modeDir.resolve("chunks/chunk-001.json")));
        assertEquals(1, client.calls);

        JsonNode merged = ChunkedReviewPipeline.merge(
                modeDir.resolve("chunks"), Mode.JAVA, repo.toString(), 8000,
                modeDir.resolve("merged.json"));

        assertEquals(0, merged.get("findings").size());
        assertEquals(2, merged.get("files_reviewed").size());
        assertTrue(Files.exists(modeDir.resolve("merged.json")));
    }

    @Test
    void emptyModeReturnsEmptyResult(@TempDir Path projectDir, @TempDir Path repo) throws Exception {
        Files.createDirectories(projectDir.resolve("docs"));
        Files.writeString(projectDir.resolve("docs/WEBTESTS.md"), "webtest knowledge");

        Path modeDir = projectDir.resolve("results/webtests");
        ChunkedReviewPipeline.aggregate(repo, Mode.WEBTESTS, modeDir.resolve("aggregation.json"));

        EmptyFindingsClient client = new EmptyFindingsClient();
        ChunkedReviewPipeline.ReviewRun reviewRun = ChunkedReviewPipeline.review(
                modeDir.resolve("aggregation.json"), Mode.WEBTESTS,
                modeDir.resolve("chunks"), 8000, client, projectDir);

        assertEquals(0, reviewRun.results().size());
        assertEquals(0, client.calls);

        JsonNode merged = ChunkedReviewPipeline.merge(
                modeDir.resolve("chunks"), Mode.WEBTESTS, repo.toString(), 8000,
                modeDir.resolve("merged.json"));

        assertEquals(0, merged.get("findings").size());
        assertEquals(0, merged.get("files_reviewed").size());
    }
}
