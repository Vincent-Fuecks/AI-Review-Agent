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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * US-007: automated test that compares a feature branch A against master in a
 * real temporary git repository (AC01-AC08). No LLM client, no network, no
 * real secrets are involved.
 */
class GitDiffToolFeatureBranchTest {

    @TempDir
    Path repo;

    @Test
    void featureBranchDiffAgainstMasterMatchesGitOutput() throws Exception {
        // AC01: fixture with an initial commit on master
        initRepo("master");
        Files.writeString(repo.resolve("shared.txt"), "base\n");
        git("add", ".");
        git("commit", "-m", "base on master");

        // AC02: branch A changes a file and adds a new file
        git("checkout", "-b", "A");
        Files.writeString(repo.resolve("shared.txt"), "changed on A\n");
        Files.writeString(repo.resolve("new-on-A.txt"), "added on A\n");
        git("add", ".");
        git("commit", "-m", "changes on A");

        // AC03: master moves on with a master-only file after the split
        git("checkout", "master");
        Files.writeString(repo.resolve("master-only.txt"), "master only\n");
        git("add", ".");
        git("commit", "-m", "master later");
        git("checkout", "A");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        // AC06: branch metadata
        assertEquals("A", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());

        // AC04: only the changes of branch A; master-only changes are excluded
        String diff = result.get("diff").asText();
        assertTrue(diff.contains("changed on A"));
        assertTrue(diff.contains("new-on-A.txt"));
        assertFalse(diff.contains("master only"));
        assertFalse(diff.contains("master-only.txt"));

        // AC05: changed_files exactly matches git diff master...A --name-only
        assertEquals(gitLines("diff", "master...A", "--name-only"), files(result));
    }

    @Test
    void fallbackOnMasterUsesHeadRange() throws Exception {
        // AC07: on the base branch the tool keeps using HEAD~1..HEAD
        initRepo("master");
        Files.writeString(repo.resolve("file.txt"), "one\n");
        git("add", ".");
        git("commit", "-m", "first");

        Files.writeString(repo.resolve("file.txt"), "two\n");
        git("add", ".");
        git("commit", "-m", "second");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        assertEquals("master", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());
        assertTrue(result.get("diff").asText().contains("+two"));
        assertEquals(List.of("file.txt"), files(result));
    }

    private void initRepo(String branch) throws Exception {
        git("init", "-b", branch);
        git("config", "user.email", "test@test.de");
        git("config", "user.name", "test");
    }

    private static List<String> files(JsonNode result) {
        List<String> files = new ArrayList<>();
        result.get("changed_files").forEach(node -> files.add(node.asText()));
        return files;
    }

    private List<String> gitLines(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        if (process.exitValue() != 0) {
            fail("git " + String.join(" ", args) + " failed: " + output);
        }
        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
        }
        return lines;
    }

    private void git(String... args) throws Exception {
        gitLines(args);
    }
}
