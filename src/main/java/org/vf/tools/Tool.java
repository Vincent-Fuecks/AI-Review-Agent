package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A tool that can be called by the model (AC06-AC09).
 */
public interface Tool {

    String name();

    String description();

    /**
     * JSON schema of the tool parameters, used for the Ollama tool definition.
     */
    JsonNode parametersSchema();

    /**
     * Executes the tool with the given arguments and returns the result
     * that is sent back to the model.
     *
     * @throws ToolException when the tool cannot be executed
     */
    JsonNode execute(JsonNode arguments) throws ToolException;
}
