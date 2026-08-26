package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GetFileToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    private JsonNode args(String path) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("path", path);
        return node;
    }

    @Test
    void readsFileInsideRepo() throws Exception {
        Files.writeString(repo.resolve("Hello.java"), "public class Hello {}");
        GetFileTool tool = new GetFileTool(repo);
        JsonNode result = tool.execute(args("Hello.java"));
        assertEquals("public class Hello {}", result.get("content").asText());
    }

    @Test
    void missingFileReturnsCleanError() throws Exception {
        GetFileTool tool = new GetFileTool(repo);
        JsonNode result = tool.execute(args("nope.txt"));
        assertTrue(result.get("error").asText().contains("File not found"));
    }

    @Test
    void rejectsTraversal() {
        GetFileTool tool = new GetFileTool(repo);
        assertThrows(ToolException.class, () -> tool.execute(args("../secret.txt")));
    }

    @Test
    void rejectsAbsolutePath() {
        GetFileTool tool = new GetFileTool(repo);
        assertThrows(ToolException.class, () -> tool.execute(args("/etc/passwd")));
    }

    @Test
    void rejectsSymlinkEscape() throws Exception {
        Path outside = Files.createTempFile("outside", ".txt");
        Files.writeString(outside, "secret");
        try {
            Files.createSymbolicLink(repo.resolve("link.txt"), outside);
            GetFileTool tool = new GetFileTool(repo);
            assertThrows(ToolException.class, () -> tool.execute(args("link.txt")));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void rejectsDirectory() throws Exception {
        Files.createDirectories(repo.resolve("sub"));
        GetFileTool tool = new GetFileTool(repo);
        assertThrows(ToolException.class, () -> tool.execute(args("sub")));
    }

    @Test
    void rejectsSensitiveEnvFile() throws Exception {
        Files.writeString(repo.resolve(".env"), "API_KEY=sk-1234567890");
        GetFileTool tool = new GetFileTool(repo);
        ToolException e = assertThrows(ToolException.class, () -> tool.execute(args(".env")));
        assertEquals(true, e.getMessage().contains("sensitive file"));
    }

    @Test
    void rejectsReviewAgentConfigFile() throws Exception {
        Files.writeString(repo.resolve("review-agent.toml"), "[[profiles]]");
        GetFileTool tool = new GetFileTool(repo);
        assertThrows(ToolException.class, () -> tool.execute(args("review-agent.toml")));
    }
}
