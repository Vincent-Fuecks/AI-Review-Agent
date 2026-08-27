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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GitDiffToolTest {

    @TempDir
    Path repo;

    @Test
    void returnsDiffAndChangedFilesOnBaseBranch() throws Exception {
        initRepo("master");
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
        assertEquals("master", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());
    }

    @Test
    void usesThreeDotDiffOnFeatureBranchAndAddsMetadata() throws Exception {
        initRepo("master");
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base");

        git("checkout", "-b", "feature");
        Files.writeString(repo.resolve("A.java"), "feature\n");
        Files.writeString(repo.resolve("B.java"), "feature-b\n");
        git("add", ".");
        git("commit", "-m", "feature work");

        // master moves on after the branch point; this must not appear in the
        // feature-branch review.
        git("checkout", "master");
        Files.writeString(repo.resolve("C.java"), "master-only\n");
        git("add", ".");
        git("commit", "-m", "master later");
        git("checkout", "feature");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        assertEquals("feature", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());

        String diff = result.get("diff").asText();
        assertTrue(diff.contains("+feature"));
        assertTrue(diff.contains("B.java"));
        assertFalse(diff.contains("master-only"));
        assertFalse(diff.contains("C.java"));

        assertEquals(List.of("A.java", "B.java"), files(result));
    }

    @Test
    void includesUncommittedChangesOnFeatureBranch() throws Exception {
        initRepo("master");
        Files.writeString(repo.resolve("A.java"), "base-a\n");
        Files.writeString(repo.resolve("B.java"), "base-b\n");
        git("add", ".");
        git("commit", "-m", "base");

        git("checkout", "-b", "feature");
        Files.writeString(repo.resolve("A.java"), "committed-a\n");
        git("add", ".");
        git("commit", "-m", "committed change");

        // staged change on A, unstaged change on B
        Files.writeString(repo.resolve("A.java"), "staged-a\n");
        git("add", "A.java");
        Files.writeString(repo.resolve("B.java"), "unstaged-b\n");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        String diff = result.get("diff").asText();
        assertTrue(diff.contains("+committed-a"));
        assertTrue(diff.contains("+staged-a"));
        assertTrue(diff.contains("+unstaged-b"));

        List<String> changed = files(result);
        assertTrue(changed.contains("A.java"));
        assertTrue(changed.contains("B.java"));
    }

    @Test
    void fallsBackOnBaseBranchAndIgnoresWorkingTreeChanges() throws Exception {
        initRepo("master");
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base");

        Files.writeString(repo.resolve("A.java"), "committed\n");
        git("add", ".");
        git("commit", "-m", "second");

        Files.writeString(repo.resolve("A.java"), "uncommitted\n");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        String diff = result.get("diff").asText();
        assertTrue(diff.contains("+committed"));
        assertFalse(diff.contains("uncommitted"));
        assertEquals("master", result.get("branch").asText());
        assertEquals("master", result.get("base_branch").asText());
    }

    @Test
    void detachedHeadFallsBackToHeadRange() throws Exception {
        initRepo("master");
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base");

        Files.writeString(repo.resolve("A.java"), "second\n");
        git("add", ".");
        git("commit", "-m", "second");

        git("checkout", "--detach");

        GitDiffTool tool = new GitDiffTool(repo);
        JsonNode result = tool.execute(null);

        assertEquals("HEAD", result.get("branch").asText());
        assertTrue(result.get("diff").asText().contains("+second"));
    }

    @Test
    void missingBaseBranchThrowsToolError() throws Exception {
        initRepo("main"); // no 'master' branch exists
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base");

        GitDiffTool tool = new GitDiffTool(repo); // base branch = master
        ToolException e = assertThrows(ToolException.class, () -> tool.execute(null));
        assertTrue(e.getMessage().contains("git command failed"));
    }

    @Test
    void customBaseBranchIsUsed() throws Exception {
        initRepo("main");
        Files.writeString(repo.resolve("A.java"), "base\n");
        git("add", ".");
        git("commit", "-m", "base");

        Files.writeString(repo.resolve("A.java"), "second\n");
        git("add", ".");
        git("commit", "-m", "second");

        git("checkout", "-b", "feature");
        Files.writeString(repo.resolve("A.java"), "feature\n");
        git("add", ".");
        git("commit", "-m", "feature change");

        GitDiffTool tool = new GitDiffTool(repo, "main");
        JsonNode result = tool.execute(null);

        assertEquals("feature", result.get("branch").asText());
        assertEquals("main", result.get("base_branch").asText());
        assertTrue(result.get("diff").asText().contains("+feature"));

        // on the base branch itself the custom base must trigger the fallback
        git("checkout", "main");
        GitDiffTool toolOnMain = new GitDiffTool(repo, "main");
        JsonNode onMain = toolOnMain.execute(null);
        assertEquals("main", onMain.get("branch").asText());
        assertEquals("main", onMain.get("base_branch").asText());
        assertTrue(onMain.get("diff").asText().contains("+second"));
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
