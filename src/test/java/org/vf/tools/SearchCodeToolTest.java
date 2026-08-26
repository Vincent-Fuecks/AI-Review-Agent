package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchCodeToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    private JsonNode args(String query) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("query", query);
        return node;
    }

    @Test
    void findsSubstringCaseInsensitive() throws Exception {
        Files.createDirectories(repo.resolve("src"));
        Files.writeString(repo.resolve("src/Service.java"),
                "line1\nprocessPayment()\nPROCESSPAYMENT2\n");
        SearchCodeTool tool = new SearchCodeTool(repo, 20);
        JsonNode result = tool.execute(args("processpayment"));
        assertEquals(2, result.get("hits").size());
        assertTrue(result.get("hits").get(0).asText().contains("Service.java:2"));
        assertFalse(result.get("truncated").asBoolean());
    }

    @Test
    void capsHitsAtMax() throws Exception {
        Files.writeString(repo.resolve("f.txt"), "hit\nhit\nhit\nhit\n");
        SearchCodeTool tool = new SearchCodeTool(repo, 2);
        JsonNode result = tool.execute(args("hit"));
        assertEquals(2, result.get("hits").size());
        assertTrue(result.get("truncated").asBoolean());
    }

    @Test
    void skipsGitDirectory() throws Exception {
        Files.createDirectories(repo.resolve(".git"));
        Files.writeString(repo.resolve(".git/config"), "hit hit hit");
        SearchCodeTool tool = new SearchCodeTool(repo, 20);
        JsonNode result = tool.execute(args("hit"));
        assertEquals(0, result.get("hits").size());
    }

    @Test
    void skipsBinaryFiles() throws Exception {
        Files.write(repo.resolve("data.bin"), new byte[]{0, 1, 2, 'h', 'i', 't'});
        SearchCodeTool tool = new SearchCodeTool(repo, 20);
        JsonNode result = tool.execute(args("hit"));
        assertEquals(0, result.get("hits").size());
    }

    @Test
    void missingQueryThrows() {
        SearchCodeTool tool = new SearchCodeTool(repo, 20);
        assertThrows(ToolException.class, () -> tool.execute(MAPPER.createObjectNode()));
    }

    @Test
    void skipsSensitiveFiles() throws Exception {
        Files.writeString(repo.resolve(".env"), "sk-1234567890 hit");
        Files.writeString(repo.resolve("A.java"), "hit");
        SearchCodeTool tool = new SearchCodeTool(repo, 20);
        JsonNode result = tool.execute(args("hit"));
        assertEquals(1, result.get("hits").size());
        assertTrue(result.get("hits").get(0).asText().contains("A.java"));
    }
}
