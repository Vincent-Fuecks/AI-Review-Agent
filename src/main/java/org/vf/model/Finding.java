package org.vf.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A single code review finding (AC13).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Finding(
        Severity severity,
        String file,
        Integer line,
        String title,
        String description,
        String recommendation) {
}
