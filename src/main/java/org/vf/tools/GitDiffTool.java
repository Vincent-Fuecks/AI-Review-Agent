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
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Returns the git diff between HEAD~1 and HEAD, including the list of
 * changed files (AC03, AC04, AC06).
 */
public final class GitDiffTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path repoRoot;

    public GitDiffTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_git_diff";
    }

    @Override
    public String description() {
        return "Returns the git diff between HEAD~1 and HEAD of the repository, "
                + "including the list of changed files.";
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
        List<String> changedFiles = lines(runGit("diff", "HEAD~1", "HEAD", "--name-only"));
        String diff = runGit("diff", "HEAD~1", "HEAD");

        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode files = MAPPER.createArrayNode();
        changedFiles.forEach(files::add);
        result.set("changed_files", files);
        result.put("diff", diff);
        return result;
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
