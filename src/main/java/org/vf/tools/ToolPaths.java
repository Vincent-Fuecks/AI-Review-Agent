package org.vf.tools;

import java.nio.file.Path;

/**
 * Central path checks for the file-reading tools (US-009 AC03): only
 * repository-relative paths inside the repository root are accepted; absolute
 * paths, {@code ..} traversal and sensitive files are rejected.
 */
final class ToolPaths {

    private ToolPaths() {
    }

    /**
     * Validates a repository-relative path and returns it resolved against the
     * repository root. The file does not need to exist (used for git-tree
     * paths as well).
     *
     * @throws ToolException when the path is absolute, escapes the repository
     *                       or points to a sensitive file
     */
    static Path requireRepoPath(Path repoRoot, String raw) throws ToolException {
        if (raw == null || raw.isBlank()) {
            throw new ToolException("Missing argument: path");
        }
        Path requested = Path.of(raw);
        if (requested.isAbsolute()) {
            throw new ToolException("Access denied: absolute paths are not allowed: " + raw);
        }
        Path resolved = repoRoot.resolve(requested).normalize();
        if (!resolved.startsWith(repoRoot)) {
            throw new ToolException("Access denied: path is outside the repository: " + raw);
        }
        if (SensitiveFileFilter.isSensitive(resolved)) {
            throw new ToolException("Access denied: sensitive file: " + raw);
        }
        return resolved;
    }

    static String classNameOf(String path) {
        String name = path.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        name = slash >= 0 ? name.substring(slash + 1) : name;
        if (name.endsWith(".java")) {
            name = name.substring(0, name.length() - ".java".length());
        }
        return name;
    }
}
