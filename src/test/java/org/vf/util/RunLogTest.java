package org.vf.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunLogTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path dir;

    @Test
    void writesOneJsonObjectPerLineWithCommonFields() throws Exception {
        ObjectNode payload = MAPPER.createObjectNode().put("hello", "world");
        try (RunLog log = new RunLog(dir, "agentic")) {
            log.event("run_start", "agentic_loop", null, null, payload);
        }

        Path file = onlyFile();
        List<String> lines = Files.readAllLines(file);
        assertEquals(1, lines.size());

        JsonNode node = MAPPER.readTree(lines.get(0));
        assertEquals("run_start", node.get("event").asText());
        assertEquals("agentic", node.get("flow").asText());
        assertEquals("agentic_loop", node.get("phase").asText());
        assertTrue(node.get("timestamp").isTextual());
        assertTrue(node.get("run_id").isTextual());
        assertTrue(node.get("iteration").isNull());
        assertTrue(node.get("chunk").isNull());
        assertEquals("world", node.get("payload").get("hello").asText());
    }

    @Test
    void redactsSecretLikeValues() throws Exception {
        ObjectNode payload = MAPPER.createObjectNode()
                .put("key", "sk-abcdefgh12345678")
                .put("auth", "Bearer abcdefgh12345678");
        try (RunLog log = new RunLog(dir, "agentic")) {
            log.event("model_response", "agentic_loop", 1, null, payload);
        }

        String content = Files.readString(onlyFile());
        assertFalse(content.contains("sk-abcdefgh"));
        assertFalse(content.contains("Bearer abcdefgh"));
        assertTrue(content.contains("***REDACTED***"));
    }

    @Test
    void createsNewFilePerRunAndNeverOverwrites() throws Exception {
        try (RunLog first = new RunLog(dir, "agentic")) {
            first.event("run_start", null, null, null, null);
        }
        try (RunLog second = new RunLog(dir, "agentic")) {
            second.event("run_start", null, null, null, null);
        }

        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.sorted().toList();
        }
        assertEquals(2, files.size());
        assertEquals(1, Files.readAllLines(files.get(0)).size());
        assertEquals(1, Files.readAllLines(files.get(1)).size());
    }

    private Path onlyFile() throws Exception {
        try (var stream = Files.list(dir)) {
            return stream.findFirst().orElseThrow();
        }
    }
}
