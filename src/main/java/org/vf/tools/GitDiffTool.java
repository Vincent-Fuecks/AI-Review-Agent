package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Returns the git diff of the current branch against the configured base
 * branch (US-005).
 *
 * <p>On a feature branch the result contains the committed changes since the
 * branch diverged from the base branch ({@code git diff <base>...<branch>})
 * plus the not-yet-committed changes of the working tree ({@code git diff
 * HEAD}, staged and unstaged). On the base branch itself and on a detached
 * HEAD the tool falls back to the previous behavior ({@code git diff HEAD~1
 * HEAD}, US-001 AC03).</p>
 */
public final class GitDiffTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Default base branch, used when the tool is constructed without one. */
    private static final String DEFAULT_BASE_BRANCH = "master";

    private final Path repoRoot;
    private final String baseBranch;

    public GitDiffTool(Path repoRoot) {
        this(repoRoot, DEFAULT_BASE_BRANCH);
    }

    public GitDiffTool(Path repoRoot, String baseBranch) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.baseBranch = baseBranch == null || baseBranch.isBlank()
                ? DEFAULT_BASE_BRANCH
                : baseBranch.trim();
    }

    @Override
    public String name() {
        return "get_git_diff";
    }

    @Override
    public String description() {
        return "Returns the git diff of the current branch against the base branch '"
                + baseBranch + "'. On a feature branch this is 'git diff " + baseBranch
                + "...<branch>' plus uncommitted working-tree changes (staged and "
                + "unstaged). On the base branch itself it falls back to 'git diff "
                + "HEAD~1 HEAD'. Also returns the list of changed files and the "
                + "current branch metadata.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", MAPPER.createObjectNode());
        schema.set("required", MAPPER.createArrayNode());
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        String branch = currentBranch();

        String diff;
        List<String> changedFiles;

        if (isFeatureBranch(branch)) {
            String committedDiff = runGit("diff", baseBranch + "..." + branch);
            String workingDiff = runGit("diff", "HEAD");
            diff = joinDiffs(committedDiff, workingDiff);

            Set<String> files = new LinkedHashSet<>();
            files.addAll(lines(runGit("diff", baseBranch + "..." + branch, "--name-only")));
            files.addAll(lines(runGit("diff", "HEAD", "--name-only")));
            changedFiles = new ArrayList<>(files);
        } else {
            // Base branch or detached HEAD: previous behavior (US-001 AC03).
            diff = runGit("diff", "HEAD~1", "HEAD");
            changedFiles = lines(runGit("diff", "HEAD~1", "HEAD", "--name-only"));
        }

        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode files = MAPPER.createArrayNode();
        changedFiles.forEach(files::add);
        result.set("changed_files", files);
        result.put("diff", diff);
        result.put("branch", branch);
        result.put("base_branch", baseBranch);
        return result;
    }

    /**
     * A branch counts as feature branch when it is neither the configured
     * base branch nor the {@code HEAD} marker of a detached HEAD.
     */
    private boolean isFeatureBranch(String branch) {
        return !branch.equals("HEAD") && !branch.equals(baseBranch);
    }

    private String currentBranch() throws ToolException {
        return runGit("rev-parse", "--abbrev-ref", "HEAD").trim();
    }

    private static String joinDiffs(String committedDiff, String workingDiff) {
        if (committedDiff.isBlank()) {
            return workingDiff;
        }
        if (workingDiff.isBlank()) {
            return committedDiff;
        }
        return committedDiff + "\n" + workingDiff;
    }

    private List<String> lines(String output) {
        List<String> result = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (!line.isBlank()) {
                result.add(line.trim());
            }
        }
        return result;
    }

    private String runGit(String... args) throws ToolException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.add("-C");
        command.add(repoRoot.toString());
        command.addAll(Arrays.asList(args));

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new ToolException("git command timed out");
            }
            if (process.exitValue() != 0) {
                throw new ToolException("git command failed: " + output.trim());
            }
            return output;
        } catch (IOException e) {
            throw new ToolException("Failed to run git: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("Interrupted while running git", e);
        }
    }
}
