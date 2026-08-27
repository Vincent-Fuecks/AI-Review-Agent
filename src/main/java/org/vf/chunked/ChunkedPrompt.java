package org.vf.chunked;

import org.vf.chunked.Chunker.Chunk;
import org.vf.prompt.Prompt;

/**
 * Builds the prompt for one chunk review (AC07, AC08).
 *
 * <p>The chunk prompt consists of the system prompt (including the
 * mode-specific knowledge from docs/ and the shared chain-of-thought review
 * stages) and the file contents of the chunk. It contains no AGENTS.md, no
 * tool definitions and no skill instructions.</p>
 */
public final class ChunkedPrompt {

    private ChunkedPrompt() {
    }

    public static String system(String modeDoc) {
        return """
                You are a code review agent. You review only the files that are provided
                in the user message. Do not assume any additional context about the repository.
                """
                + Prompt.reviewStages()
                + "\nAdditional review-specific knowledge for this review:\n"
                + modeDoc;
    }

    public static String filesBlock(Chunk chunk) {
        StringBuilder builder = new StringBuilder("Review the following files:\n\n");
        for (SourceFile file : chunk.files()) {
            builder.append("=== File: ").append(file.path()).append(" ===\n");
            builder.append(file.content());
            if (!file.content().endsWith("\n")) {
                builder.append('\n');
            }
            builder.append("=== End of file ===\n\n");
        }
        return builder.toString();
    }
}
