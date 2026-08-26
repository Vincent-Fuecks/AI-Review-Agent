package org.vf.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EnvLoaderTest {

    @TempDir
    Path projectDir;

    @Test
    void loadsEnvFileAndOsEnvWins() throws Exception {
        Files.writeString(projectDir.resolve(".env"), "KEY=from-file\nOTHER=value\n");
        Map<String, String> env = EnvLoader.load(projectDir, Map.of("KEY", "from-os"));
        assertEquals("from-os", env.get("KEY"));
        assertEquals("value", env.get("OTHER"));
    }

    @Test
    void ignoresCommentsAndBlankLines() throws Exception {
        Files.writeString(projectDir.resolve(".env"), "# comment\n\n  \nKEY=value\n");
        Map<String, String> env = EnvLoader.load(projectDir, Map.of());
        assertEquals("value", env.get("KEY"));
        assertEquals(1, env.size());
    }

    @Test
    void stripsQuotesAroundValues() throws Exception {
        Files.writeString(projectDir.resolve(".env"), "KEY=\"quoted value\"\n");
        assertEquals("quoted value", EnvLoader.load(projectDir, Map.of()).get("KEY"));
    }

    @Test
    void missingEnvFileReturnsBaseEnv() {
        Map<String, String> env = EnvLoader.load(projectDir, Map.of("A", "1"));
        assertEquals("1", env.get("A"));
    }
}
