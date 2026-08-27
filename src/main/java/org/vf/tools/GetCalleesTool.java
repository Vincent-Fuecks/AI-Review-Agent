package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Returns the names of the methods a given method calls (US-009). V0
 * heuristic: identifiers followed by {@code (} inside the extracted method
 * body, excluding Java keywords and the method's own name.
 */
public final class GetCalleesTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CALLEES = 20;
    private static final Pattern CALL = Pattern.compile("\\b([a-zA-Z_$][\\w$]*)\\s*\\(");
    private static final Set<String> KEYWORDS = Set.of(
            "if", "for", "while", "switch", "catch", "return", "new", "synchronized",
            "throw", "assert", "super", "this");

    private final Path repoRoot;

    public GetCalleesTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_callees";
    }

    @Override
    public String description() {
        return "Returns the names of the methods that the given method calls. "
                + "Use this to understand which code a method depends on.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the file that declares the "
                + "method, e.g. 'src/main/java/com/store/model/ShoppingCart.java'.");

        ObjectNode method = MAPPER.createObjectNode();
        method.put("type", "string");
        method.put("description", "Name of the method to analyze, e.g. 'checkout'.");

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
        String body = JavaSource.extractMethod(source, method);
        if (body == null) {
            throw new ToolException("Method not found: " + method + " in " + path);
        }

        Set<String> callees = new LinkedHashSet<>();
        Matcher matcher = CALL.matcher(body);
        while (matcher.find() && callees.size() < MAX_CALLEES) {
            String name = matcher.group(1);
            if (KEYWORDS.contains(name) || name.equals(method)) {
                continue;
            }
            callees.add(name);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("method", method);
        ArrayNode names = result.putArray("callees");
        callees.forEach(names::add);
        return result;
    }
}
