package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Returns the source code of a single method from a Java file (US-009).
 * Uses a string/comment-aware scanner for brace matching.
 */
public final class GetMethodTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CHARS = 8000;

    private final Path repoRoot;

    public GetMethodTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_method";
    }

    @Override
    public String description() {
        return "Returns the source code of a single method (signature and body) from a "
                + "Java file. Use this instead of get_file when you only need one method, "
                + "to save context.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the Java file, e.g. "
                + "'src/main/java/com/store/model/ShoppingCart.java'.");

        ObjectNode method = MAPPER.createObjectNode();
        method.put("type", "string");
        method.put("description", "Name of the method to extract, e.g. 'calculateTotal'. "
                + "The first method whose declaration contains this name is returned.");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("path", path);
        properties.set("method", method);
        schema.set("properties", properties);

        schema.set("required", MAPPER.createArrayNode().add("path").add("method"));
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        JsonNode pathNode = arguments == null ? null : arguments.get("path");
        JsonNode methodNode = arguments == null ? null : arguments.get("method");
        if (pathNode == null || pathNode.asText().isBlank()) {
            throw new ToolException("Missing required argument: path");
        }
        if (methodNode == null || methodNode.asText().isBlank()) {
            throw new ToolException("Missing required argument: method");
        }

        String path = pathNode.asText();
        String method = methodNode.asText();
        Path file = ToolPaths.requireRepoPath(repoRoot, path);
        if (!Files.isRegularFile(file)) {
            throw new ToolException("File not found: " + path);
        }

        String source;
        try {
            source = Files.readString(file);
        } catch (IOException e) {
            throw new ToolException("Failed to read file " + path + ": " + e.getMessage(), e);
        }

        String extracted = JavaSource.extractMethod(source, method);
        if (extracted == null) {
            throw new ToolException("Method not found: " + method + " in " + path);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("path", path);
        result.put("method", method);
        result.put("content", Tools.cap(extracted, MAX_CHARS));
        return result;
    }
}
