package org.vf.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Structured result of the agent review (AC13 / AC14).
 *
 * <p>{@code incomplete} is set when the agent loop stops because of the
 * iteration limit (AC11). {@code error} is set when the model answer could
 * not be validated or an unrecoverable error occurred.</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReviewResult(
        List<Finding> findings,
        Boolean incomplete,
        String error) {

    public static ReviewResult empty() {
        return new ReviewResult(List.of(), null, null);
    }
}
