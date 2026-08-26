package org.vf.chunked;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Phase 1 — collects all files that match the selected mode (AC01, AC02).
 * Files are kept in the order they are discovered ("so wie es kommt", Q4).
 */
public final class Aggregator {

    private static final Set<String> SKIPPED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".agents", "build", "target", "out", "node_modules", "results");

    private Aggregator() {
    }

    public static List<SourceFile> aggregate(Path repoRoot, Mode mode) throws IOException {
        List<SourceFile> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(repoRoot)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                if (isSkipped(file, repoRoot) || !mode.matches(file)) {
                    continue;
                }
                String relative = repoRoot.relativize(file).toString();
                files.add(new SourceFile(relative, Files.readString(file)));
            }
        }
        return files;
    }

    private static boolean isSkipped(Path file, Path repoRoot) {
        Path relative = repoRoot.relativize(file);
        for (Path part : relative) {
            String name = part.toString();
            if (SKIPPED_DIRS.contains(name) || name.startsWith(".")) {
                return true;
            }
        }
        return false;
    }
}
