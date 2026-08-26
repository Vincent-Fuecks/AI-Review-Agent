package org.vf.chunked;

import java.nio.file.Path;

/**
 * The two review modes of US-002 (AC01).
 */
public enum Mode {

    JAVA("java", "JAVA.md") {
        @Override
        public boolean matches(Path file) {
            return file.getFileName().toString().endsWith(".java");
        }
    },

    WEBTESTS("webtests", "WEBTESTS.md") {
        @Override
        public boolean matches(Path file) {
            return file.getFileName().toString().endsWith("WebTest.java");
        }
    };

    private final String id;
    private final String docFileName;

    Mode(String id, String docFileName) {
        this.id = id;
        this.docFileName = docFileName;
    }

    public String id() {
        return id;
    }

    public String docFileName() {
        return docFileName;
    }

    public abstract boolean matches(Path file);

    public static Mode fromId(String id) {
        for (Mode mode : values()) {
            if (mode.id.equalsIgnoreCase(id)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown mode: " + id + " (expected 'java' or 'webtests')");
    }
}
