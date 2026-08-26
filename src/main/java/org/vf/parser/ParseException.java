package org.vf.parser;

/**
 * Thrown when the model output cannot be parsed or validated (AC14).
 */
public class ParseException extends Exception {

    public ParseException(String message) {
        super(message);
    }
}
