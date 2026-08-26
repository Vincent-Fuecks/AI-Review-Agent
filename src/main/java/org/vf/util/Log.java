package org.vf.util;

/**
 * Minimal console logger with the prefixes required by AC17.
 * Never log secrets or credentials.
 */
public final class Log {

    private Log() {
    }

    public static void info(String message) {
        System.out.println("[INFO] " + message);
    }

    public static void agent(String message) {
        System.out.println("[AGENT] " + message);
    }

    public static void warn(String message) {
        System.out.println("[WARN] " + message);
    }

    public static void error(String message) {
        System.err.println("[ERROR] " + message);
    }
}
