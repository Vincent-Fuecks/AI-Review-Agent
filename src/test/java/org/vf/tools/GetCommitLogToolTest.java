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

class GetCommitLogToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void listsBranchCommitsAheadOfBase() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base commit");

        git("checkout", "-b", "feature");
        Files.writeString(repo.resolve("A.java"), "one\n");
        git("add", ".");
        git("commit", "-m", "feature one");
        Files.writeString(repo.resolve("A.java"), "two\n");
        git("add", ".");
        git("commit", "-m", "feature two");

        GetCommitLogTool tool = new GetCommitLogTool(repo, "master");
        JsonNode result = tool.execute(obj().put("base", "master"));

        assertEquals(2, result.get("commits").size());
        assertTrue(result.get("commits").get(0).asText().contains("feature two"));
        assertTrue(result.get("commits").get(1).asText().contains("feature one"));
    }

    @Test
    void respectsMaxCap() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base commit");
        git("checkout", "-b", "feature");
        for (int i = 1; i <= 3; i++) {
            Files.writeString(repo.resolve("A.java"), "v" + i + "\n");
            git("add", ".");
            git("commit", "-m", "commit " + i);
        }

        GetCommitLogTool tool = new GetCommitLogTool(repo, "master");
        JsonNode result = tool.execute(obj().put("max", 1));
        assertEquals(1, result.get("commits").size());
    }

    @Test
    void rejectsOptionInjectionBase() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base commit");

        GetCommitLogTool tool = new GetCommitLogTool(repo, "master");
        ToolException e = assertThrows(ToolException.class, () ->
                tool.execute(obj().put("base", "--all")));
        assertTrue(e.getMessage().contains("Unknown revision"));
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
