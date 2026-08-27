package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Returns the commits the current branch has ahead of the base revision
 * (US-009). The base revision is resolved to a commit SHA before use (AC03).
 */
public final class GetCommitLogTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int DEFAULT_MAX = 20;
    private static final int HARD_MAX = 50;

    private final Path repoRoot;
    private final String baseBranch;

    public GetCommitLogTool(Path repoRoot, String baseBranch) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.baseBranch = baseBranch == null || baseBranch.isBlank() ? "master" : baseBranch.trim();
    }

    @Override
    public String name() {
        return "get_commit_log";
    }

    @Override
    public String description() {
        return "Returns the list of commits (short hash and message) that the current "
                + "branch has ahead of the base revision. Use this to understand the "
                + "intent and history of the changes under review.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode base = MAPPER.createObjectNode();
        base.put("type", "string");
        base.put("description", "Git revision to compare against (branch name, tag or "
                + "commit hash). Defaults to the configured base branch, e.g. 'master'.");

        ObjectNode max = MAPPER.createObjectNode();
        max.put("type", "integer");
        max.put("description", "Maximum number of commits to return (default 20, maximum 50).");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("base", base);
        properties.set("max", max);
        schema.set("properties", properties);
        schema.set("required", MAPPER.createArrayNode());
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        JsonNode baseNode = arguments == null ? null : arguments.get("base");
        String base = baseNode == null || baseNode.isNull() || baseNode.asText().isBlank()
                ? baseBranch
                : baseNode.asText();
        String sha = GitRevisions.resolve(repoRoot, base);

        int max = DEFAULT_MAX;
        JsonNode maxNode = arguments == null ? null : arguments.get("max");
        if (maxNode != null && !maxNode.isNull() && maxNode.isIntegralNumber()) {
            max = maxNode.asInt();
        }
        max = Math.max(1, Math.min(max, HARD_MAX));

        String output = GitRunner.run(repoRoot, "log", "--oneline", "--no-merges",
                "-n", String.valueOf(max), sha + "..." + "HEAD");

        List<String> commits = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (!line.isBlank()) {
                commits.add(line.trim());
            }
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("base", sha);
        ArrayNode array = result.putArray("commits");
        commits.forEach(array::add);
        return result;
    }
}
