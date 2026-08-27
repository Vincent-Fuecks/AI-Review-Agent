package org.vf.chunked;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.vf.chunked.Chunker.Chunk;
import org.vf.llm.ChatMessage;
import org.vf.llm.ChatResponse;
import org.vf.llm.LlmClient;
import org.vf.tools.Tool;
import org.vf.util.RunLog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkReviewRunnerTest {

    private static class CapturingClient implements LlmClient {
        private final List<ChatResponse> responses;
        private int calls = 0;
        private List<Tool> lastTools;
        private List<ChatMessage> lastMessages;

        CapturingClient(List<ChatResponse> responses) {
            this.responses = responses;
        }

        @Override
        public ChatResponse chat(List<ChatMessage> messages, List<Tool> tools) {
            calls++;
            lastMessages = messages;
            lastTools = tools;
            return responses.get(Math.min(calls - 1, responses.size() - 1));
        }
    }

    @Test
    void reviewsEachChunkWithSingleCallAndNoTools() {
        List<Chunk> chunks = List.of(
                new Chunk(1, List.of(new SourceFile("a.java", "class A {}"))),
                new Chunk(2, List.of(new SourceFile("b.java", "class B {}"))));

        CapturingClient client = new CapturingClient(List.of(
                new ChatResponse("{\"findings\":[]}", List.of(), "stop"),
                new ChatResponse("""
                        {"findings":[{"severity":"HIGH","file":"b.java","line":1,
                        "title":"t","description":"d","recommendation":"r"}]}
                        """, List.of(), "stop")));

        List<ChunkReviewRunner.ChunkResult> results =
                new ChunkReviewRunner(client).review(chunks, "SYSTEM-PROMPT");

        assertEquals(2, results.size());
        assertEquals(0, results.get(0).result().findings().size());
        assertEquals(1, results.get(1).result().findings().size());
        assertEquals(2, client.calls);
        assertTrue(client.lastTools.isEmpty());
        assertTrue(client.lastMessages.get(0).content().contains("SYSTEM-PROMPT"));
        assertTrue(client.lastMessages.get(1).content().contains("class B {}"));
        assertTrue(client.lastMessages.get(1).content().contains("=== File: b.java ==="));
    }

    @Test
    void invalidJsonYieldsChunkError() {
        List<Chunk> chunks = List.of(new Chunk(1, List.of(new SourceFile("a.java", "x"))));
        CapturingClient client = new CapturingClient(List.of(
                new ChatResponse("no json here", List.of(), "stop")));

        List<ChunkReviewRunner.ChunkResult> results =
                new ChunkReviewRunner(client).review(chunks, "sys");

        assertEquals(1, results.size());
        assertNotNull(results.get(0).error());
        assertTrue(results.get(0).error().contains("invalid JSON"));
    }

    @Test
    void emitsContextResetAndModelResponsePerChunk(@TempDir Path tmp) throws Exception {
        List<Chunk> chunks = List.of(
                new Chunk(1, List.of(new SourceFile("a.java", "class A {}"))),
                new Chunk(2, List.of(new SourceFile("b.java", "class B {}"))));
        CapturingClient client = new CapturingClient(List.of(
                new ChatResponse("{\"findings\":[]}", List.of(), "stop"),
                new ChatResponse("no json", List.of(), "stop")));

        RunLog runLog = new RunLog(tmp, "chunked");
        try {
            new ChunkReviewRunner(client, runLog).review(chunks, "sys");
        } finally {
            runLog.close();
        }

        List<JsonNode> events = readEvents(tmp);
        List<JsonNode> resets = events.stream()
                .filter(n -> "context_reset".equals(n.get("event").asText()))
                .toList();
        assertEquals(2, resets.size());
        assertEquals("chunk_review_start", resets.get(0).get("payload").get("reason").asText());
        assertEquals(1, resets.get(0).get("chunk").asInt());
        assertEquals(2, resets.get(1).get("chunk").asInt());

        assertTrue(events.stream().anyMatch(n -> "model_response".equals(n.get("event").asText())));

        List<JsonNode> finals = events.stream()
                .filter(n -> "final_answer".equals(n.get("event").asText()))
                .toList();
        assertEquals(2, finals.size());
        assertEquals(true, finals.get(0).get("payload").get("success").asBoolean());
        assertEquals(false, finals.get(1).get("payload").get("success").asBoolean());
    }

    private static List<JsonNode> readEvents(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            Path file = files.findFirst().orElseThrow();
            List<JsonNode> events = new ArrayList<>();
            for (String line : Files.readAllLines(file)) {
                events.add(new ObjectMapper().readTree(line));
            }
            return events;
        }
    }
}
