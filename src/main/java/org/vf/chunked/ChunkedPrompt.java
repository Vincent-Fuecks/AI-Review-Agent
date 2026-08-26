package org.vf.chunked;

import org.vf.chunked.Chunker.Chunk;

/**
 * Builds the prompt for one chunk review (AC07, AC08).
 *
 * <p>The chunk prompt consists of the system prompt (including the
 * mode-specific knowledge from docs/) and the file contents of the chunk.
 * It contains no AGENTS.md, no tool definitions and no skill instructions.</p>
 */
public final class ChunkedPrompt {

    private ChunkedPrompt() {
    }

    public static String system(String modeDoc) {
        return """
                You are a code review agent. You review only the files that are provided
                in the user message. Do not assume any additional context about the repository.

                Look for these kinds of problems:
                - functional errors and wrong behavior
                - null handling issues
                - missing validation
                - security problems
                - error handling issues
                - relevant edge cases
                - obvious concurrency problems
                - missing important tests

                Do NOT report pure style or formatting issues.

                When you are done, output ONLY valid JSON in exactly this shape:
                {
                  "findings": [
                    {
                      "severity": "HIGH",
                      "file": "src/main/java/Example.java",
                      "line": 42,
                      "title": "Short title",
                      "description": "Detailed explanation.",
                      "recommendation": "How to fix it."
                    }
                  ]
                }

                severity must be one of: HIGH, MEDIUM, LOW.
                If you found no problems, output: {"findings": []}

                Do not add any text before or after the JSON.

                Additional review-specific knowledge for this review:
                """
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
