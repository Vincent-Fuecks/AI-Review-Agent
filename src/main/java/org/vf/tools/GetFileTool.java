package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Returns the content of a file inside the repository (AC07).
 *
 * <p>Security: only files inside the repository root are readable.
 * Absolute paths, path traversal and symlinks escaping the repository
 * are rejected.</p>
 */
public final class GetFileTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path repoRoot;

    public GetFileTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_file";
    }

    @Override
    public String description() {
        return "Returns the content of a file inside the repository. "
                + "The path must be relative to the repository root.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the file, e.g. src/main/java/Example.java");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("path", path);
        schema.set("properties", properties);

        ArrayNode required = MAPPER.createArrayNode();
        required.add("path");
        schema.set("required", required);
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        JsonNode pathNode = arguments == null ? null : arguments.get("path");
        if (pathNode == null || pathNode.asText().isBlank()) {
            throw new ToolException("Missing argument: path");
        }

        String raw = pathNode.asText();
        Path requested = Path.of(raw);
        if (requested.isAbsolute()) {
            throw new ToolException("Access denied: absolute paths are not allowed: " + raw);
        }

        Path resolved = repoRoot.resolve(requested).normalize();
        if (!resolved.startsWith(repoRoot)) {
            throw new ToolException("Access denied: path is outside the repository: " + raw);
        }

        if (!Files.exists(resolved)) {
            ObjectNode error = MAPPER.createObjectNode();
            error.put("error", "File not found: " + raw);
            return error;
        }

        try {
            Path real = resolved.toRealPath();
            Path realRoot = repoRoot.toRealPath();
            if (!real.startsWith(realRoot)) {
                throw new ToolException("Access denied: path resolves outside the repository: " + raw);
            }
            if (Files.isDirectory(real)) {
                throw new ToolException("Requested path is a directory, not a file: " + raw);
            }
            if (SensitiveFileFilter.isSensitive(real)) {
                throw new ToolException("Access denied: sensitive file: " + raw);
            }
            String content = Files.readString(real);

            ObjectNode result = MAPPER.createObjectNode();
            result.put("path", raw);
            result.put("content", content);
            return result;
        } catch (ToolException e) {
            throw e;
        } catch (IOException e) {
            throw new ToolException("Failed to read file " + raw + ": " + e.getMessage(), e);
        }
    }
}
