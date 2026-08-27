package org.vf.tools;

import java.nio.file.Path;

/**
 * Resolves model-supplied git revisions safely (US-009 AC03). A revision is
 * validated with {@code git rev-parse --verify --end-of-options <rev>^{commit}}
 * and only the returned commit SHA is used, so a revision can never be
 * interpreted as a Git option (e.g. {@code --output=...}).
 */
final class GitRevisions {

    private GitRevisions() {
    }

    /**
     * @return the commit SHA the revision resolves to
     * @throws ToolException when the revision does not resolve to a commit
     */
    static String resolve(Path repoRoot, String revision) throws ToolException {
        if (revision == null || revision.isBlank()) {
            throw new ToolException("Missing revision");
        }
        String sha;
        try {
            sha = GitRunner.run(repoRoot,
                    "rev-parse", "--verify", "--end-of-options", revision + "^{commit}").trim();
        } catch (ToolException e) {
            throw new ToolException("Unknown revision '" + revision + "': " + e.getMessage());
        }
        if (sha.isBlank()) {
            throw new ToolException("Unknown revision '" + revision + "'");
        }
        return sha;
    }
}
