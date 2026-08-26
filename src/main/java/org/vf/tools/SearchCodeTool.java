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
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Text-based, case-insensitive substring search over the repository (AC08).
 * For V0 no vector database is used.
 */
public final class SearchCodeTool implements Tool {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> SKIPPED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".agents", "build", "target", "out", "node_modules", "results");

    private final Path repoRoot;
    private final int maxHits;

    public SearchCodeTool(Path repoRoot, int maxHits) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.maxHits = maxHits;
    }

    @Override
    public String name() {
        return "search_code";
    }

    @Override
    public String description() {
        return "Searches the repository for a query string (case-insensitive substring search) "
                + "and returns matching lines as file:line with the line content.";
    }

    @Override
    public JsonNode parametersSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");

        ObjectNode query = MAPPER.createObjectNode();
        query.put("type", "string");
        query.put("description", "Text to search for, e.g. a method name");

        ObjectNode properties = MAPPER.createObjectNode();
        properties.set("query", query);
        schema.set("properties", properties);

        ArrayNode required = MAPPER.createArrayNode();
        required.add("query");
        schema.set("required", required);
        return schema;
    }

    @Override
    public JsonNode execute(JsonNode arguments) throws ToolException {
        JsonNode queryNode = arguments == null ? null : arguments.get("query");
        if (queryNode == null || queryNode.asText().isBlank()) {
            throw new ToolException("Missing argument: query");
        }
        String query = queryNode.asText();
        String queryLower = query.toLowerCase(Locale.ROOT);

        List<String> hits = new ArrayList<>();
        boolean truncated = false;

        try (Stream<Path> stream = Files.walk(repoRoot)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                if (isSkipped(file) || SensitiveFileFilter.isSensitive(file)) {
                    continue;
                }
                if (hits.size() >= maxHits) {
                    truncated = true;
                    break;
                }
                searchInFile(file, queryLower, hits);
            }
        } catch (IOException e) {
            throw new ToolException("Failed to search the repository: " + e.getMessage(), e);
        }

        if (hits.size() >= maxHits) {
            truncated = true;
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("query", query);
        ArrayNode hitsNode = MAPPER.createArrayNode();
        hits.forEach(hitsNode::add);
        result.set("hits", hitsNode);
        result.put("truncated", truncated);
        return result;
    }

    private boolean isSkipped(Path file) {
        Path relative = repoRoot.relativize(file);
        for (Path part : relative) {
            String name = part.toString();
            if (SKIPPED_DIRS.contains(name) || name.startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private void searchInFile(Path file, String queryLower, List<String> hits) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            return;
        }
        for (byte b : bytes) {
            if (b == 0) {
                return; // binary file
            }
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        String[] lines = text.split("\n", -1);
        Path relative = repoRoot.relativize(file);
        for (int i = 0; i < lines.length; i++) {
            if (hits.size() >= maxHits) {
                return;
            }
            String line = lines[i].stripTrailing();
            if (line.toLowerCase(Locale.ROOT).contains(queryLower)) {
                hits.add(relative + ":" + (i + 1) + "\n" + line.trim());
            }
        }
    }
}
