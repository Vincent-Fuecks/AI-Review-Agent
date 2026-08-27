package org.vf.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Shared git CLI runner for the review tools. Uses {@code git -C <repo>}
 * through {@link ProcessBuilder} (never a shell) with a 30 second timeout.
 */
final class GitRunner {

    private GitRunner() {
    }

    static String run(Path repoRoot, String... args) throws ToolException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.add("-C");
        command.add(repoRoot.toString());
        command.addAll(Arrays.asList(args));

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new ToolException("git command timed out");
            }
            if (process.exitValue() != 0) {
                throw new ToolException("git command failed: " + output.trim());
            }
            return output;
        } catch (IOException e) {
            throw new ToolException("Failed to run git: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("Interrupted while running git", e);
        }
    }
}
