package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Finds the call sites of a method, scoped by the class of the given file
 * (US-009): lines containing {@code ClassName.method(} are always reported;
 * plain {@code method(} occurrences are reported only in files that reference
 * the class. The declaring file itself is excluded.
 */
public final class GetCallersTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_HITS = 20;
    private static final Set<String> SKIPPED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".agents", "build", "target", "out", "node_modules", "results");

    private final Path repoRoot;

    public GetCallersTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_callers";
    }

    @Override
    public String description() {
        return "Returns the call sites (file:line with the code line) of a given method, "
                + "scoped to the class of the given file. Use this to see who is affected "
                + "when the method's behavior or signature changes.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the file that declares the "
                + "method, e.g. 'src/main/java/com/store/model/Customer.java'. The class "
                + "name is derived from this file to scope the search.");

        ObjectNode method = MAPPER.createObjectNode();
        method.put("type", "string");
        method.put("description", "Name of the method whose callers are searched, "
                + "e.g. 'deductBalance'.");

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
        ToolPaths.requireRepoPath(repoRoot, path);
        String className = ToolPaths.classNameOf(path);
        Path declaringFile = repoRoot.resolve(path).normalize();

        String scopedPattern = className + "." + method + "(";
        String plainPattern = method + "(";

        ArrayNode callers = MAPPER.createArrayNode();
        try (Stream<Path> stream = Files.walk(repoRoot)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                if (callers.size() >= MAX_HITS) {
                    break;
                }
                if (isSkipped(file) || file.equals(declaringFile) || SensitiveFileFilter.isSensitive(file)) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                boolean referencesClass = String.join("\n", lines).contains(className);
                for (int i = 0; i < lines.size() && callers.size() < MAX_HITS; i++) {
                    String line = lines.get(i);
                    boolean hit = line.contains(scopedPattern)
                            || (referencesClass && line.contains(plainPattern));
                    if (hit) {
                        ObjectNode entry = callers.addObject();
                        entry.put("file", repoRoot.relativize(file).toString().replace('\\', '/'));
                        entry.put("line", i + 1);
                        entry.put("code", line.trim());
                    }
                }
            }
        } catch (IOException e) {
            throw new ToolException("Failed to search callers: " + e.getMessage(), e);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("class", className);
        result.put("method", method);
        result.set("callers", callers);
        return result;
    }

    private boolean isSkipped(Path file) {
        Path relative = repoRoot.relativize(file);
        for (Path part : relative) {
            if (SKIPPED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        return false;
    }
}
