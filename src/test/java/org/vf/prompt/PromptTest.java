package org.vf.prompt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptTest {

    @Test
    void containsToolsAndOutputContract() {
        String prompt = Prompt.system();
        assertTrue(prompt.contains("get_git_diff"));
        assertTrue(prompt.contains("get_file"));
        assertTrue(prompt.contains("search_code"));
        assertTrue(prompt.contains("\"findings\""));
        assertTrue(prompt.contains("HIGH"));
        assertTrue(prompt.contains("MEDIUM"));
        assertTrue(prompt.contains("LOW"));
        assertTrue(prompt.contains("Do NOT report pure style or formatting issues"));
    }
}
