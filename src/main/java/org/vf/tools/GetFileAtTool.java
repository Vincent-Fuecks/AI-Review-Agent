package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;

/**
 * Returns the content of a file as it existed at a git revision (US-009).
 * The revision is resolved to a commit SHA before use (AC03).
 */
public final class GetFileAtTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CHARS = 8000;

    private final Path repoRoot;
    private final String baseBranch;

    public GetFileAtTool(Path repoRoot, String baseBranch) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.baseBranch = baseBranch == null || baseBranch.isBlank() ? "master" : baseBranch.trim();
    }

    @Override
    public String name() {
        return "get_file_at";
    }

    @Override
    public String description() {
        return "Returns the content of a file as it existed at a given git revision, "
                + "e.g. the base branch. Use this to compare the old version of a "
                + "changed file with the current version.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode baseRevision = MAPPER.createObjectNode();
        baseRevision.put("type", "string");
        baseRevision.put("description", "Git revision to read from: branch name, tag or "
                + "commit hash (e.g. 'master' or 'HEAD~1'). Defaults to the configured base branch.");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the file, e.g. "
                + "'src/main/java/com/store/model/ShoppingCart.java'.");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("base_revision", baseRevision);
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

        JsonNode revisionNode = arguments.get("base_revision");
        String revision = revisionNode == null || revisionNode.isNull() || revisionNode.asText().isBlank()
                ? baseBranch
                : revisionNode.asText();

        String sha = GitRevisions.resolve(repoRoot, revision);
        String content = GitRunner.run(repoRoot, "show", sha + ":" + path);

        ObjectNode result = MAPPER.createObjectNode();
        result.put("revision", sha);
        result.put("path", path);
        result.put("content", Tools.cap(content, MAX_CHARS));
        return result;
    }
}
