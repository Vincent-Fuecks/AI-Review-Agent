package org.vf.chunked;

/**
 * A source file collected during the aggregation phase.
 *
 * @param path    repository-relative path
 * @param content full file content
 */
public record SourceFile(String path, String content) {
}
