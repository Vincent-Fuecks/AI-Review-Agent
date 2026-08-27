package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;

/**
 * Returns the diff for a single file with the same composition semantics as
 * {@link GitDiffTool} (US-009): on a feature branch the committed three-dot
 * diff plus uncommitted working-tree changes, filtered to one path; on the
 * base branch / detached HEAD the {@code HEAD~1 HEAD} diff.
 */
public final class GetFileDiffTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CHARS = 8000;

    private final Path repoRoot;
    private final String baseBranch;

    public GetFileDiffTool(Path repoRoot, String baseBranch) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.baseBranch = baseBranch == null || baseBranch.isBlank() ? "master" : baseBranch.trim();
    }

    @Override
    public String name() {
        return "get_file_diff";
    }

    @Override
    public String description() {
        return "Returns the diff for a single file: the committed changes of the current "
                + "branch against the base branch plus the uncommitted working-tree changes, "
                + "restricted to the given path. Use this instead of get_git_diff when the "
                + "full diff is too large.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the file to diff, e.g. "
                + "'src/main/java/com/store/model/ShoppingCart.java'.");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("path", path);
        schema.set("properties", properties);
        schema.set("required", MAPPER.createArrayNode().add("path"));
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        JsonNode pathNode = arguments == null ? null : arguments.get("path");
        if (pathNode == null || pathNode.asText().isBlank()) {
            throw new ToolException("Missing required argument: path");
        }
        String path = pathNode.asText();
        ToolPaths.requireRepoPath(repoRoot, path);

        String branch = GitRunner.run(repoRoot, "rev-parse", "--abbrev-ref", "HEAD").trim();
        boolean featureBranch = !branch.equals("HEAD") && !branch.equals(baseBranch);

        String diff;
        if (featureBranch) {
            String committed = GitRunner.run(repoRoot, "diff",
                    baseBranch + "..." + branch, "--", path);
            String working = GitRunner.run(repoRoot, "diff", "HEAD", "--", path);
            diff = join(committed, working);
        } else {
            diff = GitRunner.run(repoRoot, "diff", "HEAD~1", "HEAD", "--", path);
        }

        if (diff.isBlank()) {
            throw new ToolException("No diff found for path: " + path);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("path", path);
        result.put("branch", branch);
        result.put("base_branch", baseBranch);
        result.put("diff", Tools.cap(diff, MAX_CHARS));
        return result;
    }

    private static String join(String committed, String working) {
        if (committed.isBlank()) {
            return working;
        }
        if (working.isBlank()) {
            return committed;
        }
        return committed + "\n" + working;
    }
}
