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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetFileDiffToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void returnsPerFileDiffOnFeatureBranch() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "one\n");
        Files.writeString(repo.resolve("B.java"), "b\n");
        git("add", ".");
        git("commit", "-m", "base");

        git("checkout", "-b", "feature");
        Files.writeString(repo.resolve("A.java"), "two\n");
        Files.writeString(repo.resolve("B.java"), "changed-b\n");
        git("add", ".");
        git("commit", "-m", "feature change");

        GetFileDiffTool tool = new GetFileDiffTool(repo, "master");
        JsonNode result = tool.execute(obj().put("path", "A.java"));

        assertEquals("feature", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());
        String diff = result.get("diff").asText();
        assertTrue(diff.contains("+two"));
        assertFalse(diff.contains("B.java"));
    }

    @Test
    void fallsBackOnBaseBranch() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "one\n");
        git("add", ".");
        git("commit", "-m", "first");
        Files.writeString(repo.resolve("A.java"), "two\n");
        git("add", ".");
        git("commit", "-m", "second");

        GetFileDiffTool tool = new GetFileDiffTool(repo, "master");
        JsonNode result = tool.execute(obj().put("path", "A.java"));
        assertTrue(result.get("diff").asText().contains("+two"));
    }

    @Test
    void unknownPathYieldsToolError() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "one\n");
        git("add", ".");
        git("commit", "-m", "first");

        GetFileDiffTool tool = new GetFileDiffTool(repo, "master");
        assertThrows(ToolException.class, () -> tool.execute(obj().put("path", "Nope.java")));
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
