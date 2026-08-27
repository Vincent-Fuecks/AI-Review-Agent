package org.vf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.vf.model.ReviewResult;
import org.vf.parser.ReviewParser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the US-007 gold-standard document: it must be parseable by the
 * review agent's own parser and, when the KI-Review test repository is
 * available, consistent with the committed code on test-branch.
 */
class GoldStandardTest {

    private static final Path GOLD_STANDARD = Path.of("US", "007-gold-standard.md");
    private static final Path REVIEW_REPO = Path.of(
            System.getProperty("ki.review.repo", "/home/vincent/Desktop/Repository/KI-Review"));
    private static final String GOLD_COMMIT = "7ae6307";
    private static final String MISSING_TESTS_FILE = "src/test/java/com/store";

    private static final Pattern JSON_FENCE = Pattern.compile(
            "```json\\s*(\\{.*?\\})\\s*```", Pattern.DOTALL);

    @Test
    void goldStandardIsParseableByTheReviewAgent() throws Exception {
        String json = extractJson(Files.readString(GOLD_STANDARD));
        ReviewResult result = ReviewParser.parse(json);
        assertEquals(13, result.findings().size());
    }

    @Test
    void goldStandardIsConsistentWithTheTestRepository() throws Exception {
        Assumptions.assumeTrue(Files.isDirectory(REVIEW_REPO),
                "KI-Review test repository not available at " + REVIEW_REPO);

        JsonNode root = new ObjectMapper().readTree(extractJson(Files.readString(GOLD_STANDARD)));
        Set<String> changed = new HashSet<>(git(REVIEW_REPO,
                "diff", GOLD_COMMIT + "^", GOLD_COMMIT, "--name-only"));

        for (JsonNode finding : root.get("findings")) {
            String file = finding.get("file").asText();
            if (MISSING_TESTS_FILE.equals(file)) {
                // The missing-tests entry points to a directory that must not exist.
                assertFalse(Files.exists(REVIEW_REPO.resolve(file)),
                        "Missing-tests entry points to an existing path: " + file);
                continue;
            }
            assertTrue(changed.contains(file),
                    "Gold-standard file is not part of the branch diff: " + file);

            JsonNode lineNode = finding.get("line");
            if (lineNode != null && !lineNode.isNull()) {
                int line = lineNode.asInt();
                int fileLines = countLines(REVIEW_REPO, file);
                assertTrue(line >= 1 && line <= fileLines,
                        "Gold-standard line " + line + " is outside file " + file
                                + " (" + fileLines + " lines)");
            }
        }
    }

    private static int countLines(Path repo, String file) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                "git", "-C", repo.toString(), "show", GOLD_COMMIT + ":" + file));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        assertEquals(0, process.exitValue(), "git show failed for " + file + ": " + output);
        String[] lines = output.split("\\n", -1);
        int count = lines.length;
        if (count > 0 && lines[count - 1].isEmpty()) {
            count--; // trailing newline does not start a new line
        }
        return count;
    }

    private static String extractJson(String markdown) {
        Matcher matcher = JSON_FENCE.matcher(markdown);
        assertTrue(matcher.find(), "Gold standard document contains no ```json block");
        return matcher.group(1);
    }

    private static List<String> git(Path repo, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        assertEquals(0, process.exitValue(), "git " + String.join(" ", args) + " failed: " + output);
        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }
}
