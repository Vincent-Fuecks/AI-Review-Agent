package org.vf.prompt;

import org.junit.jupiter.api.Test;

import org.vf.chunked.ChunkedPrompt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptTest {

    @Test
    void containsToolsAndOutputContract() {
        String prompt = Prompt.system();
        assertTrue(prompt.contains("get_git_diff"));
        assertTrue(prompt.contains("get_file"));
        assertTrue(prompt.contains("get_file_at"));
        assertTrue(prompt.contains("get_file_diff"));
        assertTrue(prompt.contains("get_method"));
        assertTrue(prompt.contains("get_tests"));
        assertTrue(prompt.contains("get_callers"));
        assertTrue(prompt.contains("get_callees"));
        assertTrue(prompt.contains("get_commit_log"));
        assertTrue(prompt.contains("search_code"));
        assertTrue(prompt.contains("\"findings\""));
        assertTrue(prompt.contains("HIGH"));
        assertTrue(prompt.contains("MEDIUM"));
        assertTrue(prompt.contains("LOW"));
        assertTrue(prompt.contains("Stage 1 — SCOPE"));
        assertTrue(prompt.contains("Stage 4 — FILTER"));
        assertTrue(prompt.contains("Stage 5 — FORMAT"));
        assertTrue(prompt.contains("pure style or formatting issues"));
    }

    @Test
    void chunkedPromptContainsTheStagesWithoutTools() {
        String prompt = ChunkedPrompt.system("MODE-DOC");
        assertTrue(prompt.contains("Stage 1 — SCOPE"));
        assertTrue(prompt.contains("Stage 2 — FIND"));
        assertTrue(prompt.contains("Stage 3 — VERIFY"));
        assertTrue(prompt.contains("Stage 4 — FILTER"));
        assertTrue(prompt.contains("Stage 5 — FORMAT"));
        assertTrue(prompt.contains("MODE-DOC"));
        assertFalse(prompt.contains("get_git_diff"));
    }
}
