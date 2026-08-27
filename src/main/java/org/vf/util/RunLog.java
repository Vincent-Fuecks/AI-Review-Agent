package org.vf.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Structured NDJSON run log (US-008). Every run writes a new, unique file
 * under {@code results/logs/}; existing files are never overwritten. Each
 * event is one JSON object per line with the common correlation fields
 * {@code timestamp}, {@code run_id}, {@code flow}, {@code event},
 * {@code phase}, {@code iteration}, {@code chunk} and a redacted
 * {@code payload}.
 *
 * <p>Log writes are best-effort: IO errors only produce a console warning and
 * never break the review (AC08).</p>
 */
public final class RunLog implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final String runId;
    private final String flow;
    private final Path file;
    private final BufferedWriter writer;

    /**
     * Creates a new run log file in {@code logDir}. The file name is unique per
     * run; an existing file is never overwritten.
     */
    public RunLog(Path logDir, String flow) throws IOException {
        this.flow = flow;
        this.runId = LocalDateTime.now().format(STAMP)
                + "-" + Long.toUnsignedString(SEQUENCE.incrementAndGet(), 36);
        Files.createDirectories(logDir);
        this.file = uniqueFile(logDir);
        this.writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
    }

    public String runId() {
        return runId;
    }

    public Path file() {
        return file;
    }

    /**
     * Appends one event as a single JSON line. All payload values are redacted
     * with {@link SecretRedactor} before they are written.
     */
    public void event(String event, String phase, Integer iteration, Integer chunk, JsonNode payload) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("timestamp", Instant.now().toString());
        node.put("run_id", runId);
        node.put("flow", flow);
        node.put("event", event);
        if (phase == null) {
            node.putNull("phase");
        } else {
            node.put("phase", phase);
        }
        if (iteration == null) {
            node.putNull("iteration");
        } else {
            node.put("iteration", iteration);
        }
        if (chunk == null) {
            node.putNull("chunk");
        } else {
            node.put("chunk", chunk);
        }
        node.set("payload", payload == null ? MAPPER.createObjectNode() : payload);

        synchronized (this) {
            try {
                writer.write(SecretRedactor.redact(MAPPER.writeValueAsString(node)));
                writer.newLine();
                writer.flush();
            } catch (IOException e) {
                Log.warn("Failed to write run log " + file + ": " + e.getMessage());
            }
        }
    }

    /** Convenience overload for events without stage information. */
    public void event(String event, JsonNode payload) {
        event(event, null, null, null, payload);
    }

    @Override
    public void close() {
        synchronized (this) {
            try {
                writer.close();
            } catch (IOException e) {
                Log.warn("Failed to close run log " + file + ": " + e.getMessage());
            }
        }
    }

    private Path uniqueFile(Path logDir) throws IOException {
        Path candidate = logDir.resolve("run-" + runId + ".ndjson");
        int suffix = 1;
        while (Files.exists(candidate)) {
            candidate = logDir.resolve("run-" + runId + "-" + (suffix++) + ".ndjson");
        }
        return candidate;
    }
}
