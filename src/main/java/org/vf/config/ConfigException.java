package org.vf.config;

/**
 * Thrown when required configuration is missing or invalid.
 */
public class ConfigException extends RuntimeException {
    public ConfigException(String message) {
        super(message);
    }
}
