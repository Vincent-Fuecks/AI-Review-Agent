package org.vf.tools;

/**
 * Thrown when a tool call fails. The message is returned to the model
 * as an error tool result.
 */
public class ToolException extends Exception {

    public ToolException(String message) {
        super(message);
    }

    public ToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
