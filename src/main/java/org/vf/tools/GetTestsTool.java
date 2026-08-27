package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds the test files (and recognizable test methods) that reference a
 * production class (US-009). Searches {@code src/test} only, read-only,
 * capped output.
 */
public final class GetTestsTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_FILES = 20;
    private static final int MAX_METHODS = 20;
    private static final Pattern METHOD_DECL = Pattern.compile("void\\s+\\w+\\s*\\(");

    private final Path repoRoot;

    public GetTestsTool(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "get_tests";
    }

    @Override
    public String description() {
        return "Returns the test files and matching test methods that reference the given "
                + "production file or its class. Use this to check whether a change is "
                + "covered by tests.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode path = MAPPER.createObjectNode();
        path.put("type", "string");
        path.put("description", "Repository-relative path of the production file, e.g. "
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

        String className = ToolPaths.classNameOf(path);
        Path testDir = repoRoot.resolve("src").resolve("test");
        if (!Files.isDirectory(testDir)) {
            return emptyResult(className);
        }

        ArrayNode tests = MAPPER.createArrayNode();
        try (Stream<Path> stream = Files.walk(testDir)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                if (tests.size() >= MAX_FILES) {
                    break;
                }
                if (SensitiveFileFilter.isSensitive(file)) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (!name.endsWith("Test.java") && !name.endsWith("Tests.java")) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                List<String> methods = new ArrayList<>();
                for (int i = 0; i < lines.size() && methods.size() < MAX_METHODS; i++) {
                    String line = lines.get(i);
                    if (!METHOD_DECL.matcher(line).find()) {
                        continue;
                    }
                    // The method body (next lines) must reference the class.
                    int end = Math.min(lines.size(), i + 25);
                    StringBuilder window = new StringBuilder();
                    for (int j = i; j < end; j++) {
                        window.append(lines.get(j)).append('\n');
                    }
                    if (window.toString().contains(className)) {
                        methods.add((i + 1) + ": " + line.trim());
                    }
                }
                if (!methods.isEmpty()) {
                    ObjectNode entry = tests.addObject();
                    entry.put("file", repoRoot.relativize(file).toString().replace('\\', '/'));
                    ArrayNode methodNode = entry.putArray("methods");
                    methods.forEach(methodNode::add);
                }
            }
        } catch (IOException e) {
            throw new ToolException("Failed to search tests: " + e.getMessage(), e);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("class", className);
        result.set("tests", tests);
        return result;
    }

    private static JsonNode emptyResult(String className) {
        ObjectNode result = MAPPER.createObjectNode();
        result.put("class", className);
        result.set("tests", MAPPER.createArrayNode());
        return result;
    }
}
