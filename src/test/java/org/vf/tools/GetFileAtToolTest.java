package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetFileAtToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void returnsOldVersionAtRevision() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "old\n");
        git("add", ".");
        git("commit", "-m", "first");

        Files.writeString(repo.resolve("A.java"), "new\n");
        git("add", ".");
        git("commit", "-m", "second");

        GetFileAtTool tool = new GetFileAtTool(repo, "master");
        JsonNode result = tool.execute(obj()
                .put("base_revision", "HEAD~1")
                .put("path", "A.java"));

        assertEquals("old\n", result.get("content").asText());
        assertEquals("A.java", result.get("path").asText());
    }

    @Test
    void rejectsOptionInjectionRevision() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "x\n");
        git("add", ".");
        git("commit", "-m", "first");

        GetFileAtTool tool = new GetFileAtTool(repo, "master");
        ToolException e = assertThrows(ToolException.class, () ->
                tool.execute(obj()
                        .put("base_revision", "--output=/tmp/pwn")
                        .put("path", "A.java")));
        assertTrue(e.getMessage().contains("Unknown revision"));
    }

    @Test
    void rejectsSensitiveFile() throws Exception {
        initRepo();
        Files.writeString(repo.resolve(".env"), "SECRET=1\n");
        git("add", ".");
        git("commit", "-m", "secret");

        GetFileAtTool tool = new GetFileAtTool(repo, "master");
        ToolException e = assertThrows(ToolException.class, () ->
                tool.execute(obj().put("path", ".env")));
        assertTrue(e.getMessage().contains("sensitive"));
    }

    @Test
    void missingFileYieldsToolError() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "x\n");
        git("add", ".");
        git("commit", "-m", "first");

        GetFileAtTool tool = new GetFileAtTool(repo, "master");
        assertThrows(ToolException.class, () ->
                tool.execute(obj().put("path", "Nope.java")));
    }

    private ObjectNode obj() {
        return MAPPER.createObjectNode();
    }

    private void initRepo() throws Exception {
        git("init", "-b", "master");
        git("config", "user.email", "test@test.de");
        git("config", "user.name", "test");
    }

    private void git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        if (process.exitValue() != 0) {
            fail("git " + String.join(" ", args) + " failed: " + output);
        }
    }
}
