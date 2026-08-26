package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GitDiffToolTest {

    @TempDir
    Path repo;

    @Test
    void returnsDiffAndChangedFiles() throws Exception {
        git("init");
        git("config", "user.email", "test@test.de");
        git("config", "user.name", "test");
        Files.writeString(repo.resolve("A.java"), "old\n");
        git("add", ".");
        git("commit", "-m", "init");

        Files.writeString(repo.resolve("A.java"), "new\n");
        Files.writeString(repo.resolve("B.java"), "b\n");
        git("add", ".");
        git("commit", "-m", "change");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        assertEquals(2, result.get("changed_files").size());
        String diff = result.get("diff").asText();
        assertTrue(diff.contains("+new"));
        assertTrue(diff.contains("B.java"));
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
