package org.vf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.vf.agent.AgentLoop;
import org.vf.chunked.ChunkedReviewPipeline;
import org.vf.chunked.Mode;
import org.vf.config.Config;
import org.vf.config.ConfigException;
import org.vf.llm.DeepSeekClient;
import org.vf.llm.LlmClient;
import org.vf.llm.OllamaClient;
import org.vf.model.Finding;
import org.vf.model.ReviewResult;
import org.vf.tools.GetFileTool;
import org.vf.tools.GitDiffTool;
import org.vf.tools.SearchCodeTool;
import org.vf.tools.ToolRegistry;
import org.vf.util.Log;

/**
 * Entry point.
 *
 * <p>US-001 (agentic diff review):</p>
 * <pre>java -jar review-agent.jar &lt;path-to-repository&gt;</pre>
 *
 * <p>US-002 (context-minimal chunked review):</p>
 * <pre>
 * java -jar review-agent.jar aggregate --mode java|webtests &lt;repo&gt;
 * java -jar review-agent.jar review    --mode java|webtests &lt;repo&gt;
 * java -jar review-agent.jar merge     --mode java|webtests &lt;repo&gt;
 * java -jar review-agent.jar run       --mode java|webtests &lt;repo&gt;
 * </pre>
 */
public final class Main {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        if (args.length >= 1 && isChunkedCommand(args[0])) {
            return runChunked(args);
        }
        return runAgentic(args);
    }

    private static boolean isChunkedCommand(String arg) {
        return arg.equals("aggregate") || arg.equals("review")
                || arg.equals("merge") || arg.equals("run");
    }

    // ------------------------------------------------------------------
    // US-001 agentic diff review
    // ------------------------------------------------------------------

    private static int runAgentic(String[] args) {
        if (args.length != 1) {
            printUsage();
            return 2;
        }

        Path repoPath = Path.of(args[0]).toAbsolutePath().normalize();
        if (!Files.isDirectory(repoPath)) {
            Log.error("Repository not found: " + repoPath);
            return 2;
        }
        if (!isGitRepository(repoPath)) {
            Log.error("Path is not a Git repository: " + repoPath);
            return 2;
        }

        Config config;
        try {
            config = Config.fromEnv();
        } catch (ConfigException e) {
            Log.error(e.getMessage());
            return 2;
        }

        Log.info("Starting code review");
        Log.info("Repository: " + repoPath);

        LlmClient client;
        try {
            client = createClient(config, 0.0);
        } catch (IOException e) {
            Log.error(e.getMessage());
            return 2;
        }

        ToolRegistry registry = new ToolRegistry();
        registry.register(new GitDiffTool(repoPath));
        registry.register(new GetFileTool(repoPath));
        registry.register(new SearchCodeTool(repoPath, config.searchMaxHits()));

        AgentLoop loop = new AgentLoop(client, registry, config.maxAgentIterations(),
                config.maxJsonRetries(), config.maxRepeatedToolCalls(),
                config.maxConsecutiveToolErrors());
        ReviewResult result = loop.run();

        writeResultFile(config, result);

        if (Boolean.TRUE.equals(result.incomplete())) {
            Log.error("Review incomplete: " + result.error());
        } else if (result.error() != null) {
            Log.error("Review failed: " + result.error());
        }

        List<Finding> findings = result.findings() == null ? List.of() : result.findings();
        Log.info("Findings: " + findings.size());
        for (Finding finding : findings) {
            String location = finding.file() + (finding.line() != null ? ":" + finding.line() : "");
            Log.info("  - [" + finding.severity() + "] " + location + " " + finding.title());
        }

        return result.error() == null && !Boolean.TRUE.equals(result.incomplete()) ? 0 : 1;
    }

    // ------------------------------------------------------------------
    // US-002 context-minimal chunked review
    // ------------------------------------------------------------------

    private static int runChunked(String[] args) {
        String command = args[0];
        Mode mode = null;
        Path repoPath = null;

        for (int i = 1; i < args.length; i++) {
            if ("--mode".equals(args[i]) && i + 1 < args.length) {
                try {
                    mode = Mode.fromId(args[++i]);
                } catch (IllegalArgumentException e) {
                    Log.error(e.getMessage());
                    return 2;
                }
            } else if (repoPath == null) {
                repoPath = Path.of(args[i]).toAbsolutePath().normalize();
            }
        }

        if (mode == null || repoPath == null) {
            printUsage();
            return 2;
        }
        if (!Files.isDirectory(repoPath)) {
            Log.error("Repository not found: " + repoPath);
            return 2;
        }

        Config config;
        try {
            config = Config.fromEnv();
        } catch (ConfigException e) {
            Log.error(e.getMessage());
            return 2;
        }

        Path projectDir = Path.of("").toAbsolutePath().normalize();
        Path modeDir = projectDir.resolve(config.resultsDir()).resolve(mode.id()).toAbsolutePath().normalize();
        Path aggregationFile = modeDir.resolve("aggregation.json");
        Path chunksDir = modeDir.resolve("chunks");
        Path mergedFile = modeDir.resolve("merged.json");

        Log.info("US-002 " + command + " mode=" + mode.id() + " repo=" + repoPath);
        try {
            switch (command) {
                case "aggregate" -> {
                    ChunkedReviewPipeline.aggregate(repoPath, mode, aggregationFile);
                    return 0;
                }
                case "review" -> {
                    LlmClient client = createClient(config, config.reviewTemperature());
                    ChunkedReviewPipeline.ReviewRun reviewRun =
                            ChunkedReviewPipeline.review(aggregationFile, mode, chunksDir,
                                    config.reviewContextBudgetTokens(), client, projectDir);
                    long errorChunks = reviewRun.results().stream().filter(r -> r.error() != null).count();
                    Log.info("Review finished: " + reviewRun.results().size() + " chunks, "
                            + errorChunks + " with errors");
                    return errorChunks == 0 ? 0 : 1;
                }
                case "merge" -> {
                    JsonNode merged = ChunkedReviewPipeline.merge(chunksDir, mode,
                            repoPath.toString(), config.reviewContextBudgetTokens(), mergedFile);
                    printMerged(merged);
                    return merged.path("chunk_errors").size() == 0 ? 0 : 1;
                }
                case "run" -> {
                    ChunkedReviewPipeline.aggregate(repoPath, mode, aggregationFile);
                    LlmClient client = createClient(config, config.reviewTemperature());
                    ChunkedReviewPipeline.ReviewRun reviewRun =
                            ChunkedReviewPipeline.review(aggregationFile, mode, chunksDir,
                                    config.reviewContextBudgetTokens(), client, projectDir);
                    JsonNode merged = ChunkedReviewPipeline.merge(chunksDir, mode,
                            repoPath.toString(), config.reviewContextBudgetTokens(), mergedFile);
                    printMerged(merged);
                    long errorChunks = reviewRun.results().stream().filter(r -> r.error() != null).count();
                    return errorChunks == 0 && merged.path("chunk_errors").size() == 0 ? 0 : 1;
                }
                default -> {
                    printUsage();
                    return 2;
                }
            }
        } catch (IOException e) {
            Log.error(e.getMessage());
            return 1;
        } catch (IllegalArgumentException e) {
            Log.error(e.getMessage());
            return 2;
        }
    }

    private static void printMerged(JsonNode merged) {
        JsonNode findings = merged.get("findings");
        Log.info("Findings: " + findings.size());
        for (JsonNode finding : findings) {
            String location = finding.path("file").asText("");
            if (finding.hasNonNull("line")) {
                location += ":" + finding.get("line").asInt();
            }
            Log.info("  - [" + finding.path("severity").asText("?") + "] " + location
                    + " " + finding.path("title").asText(""));
        }
        JsonNode errors = merged.get("chunk_errors");
        if (errors.size() > 0) {
            for (JsonNode error : errors) {
                Log.error(error.asText());
            }
        }
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    private static LlmClient createClient(Config config, double temperature) throws IOException {
        if ("deepseek".equals(config.llmProvider())) {
            Log.info("LLM: deepseek model=" + config.deepSeekModel()
                    + " baseUrl=" + config.deepSeekBaseUrl());
            return new DeepSeekClient(config.deepSeekBaseUrl(), config.deepSeekModel(),
                    config.deepSeekApiKey(), temperature);
        }
        Log.info("Ollama: " + config.ollamaUrl() + " model=" + config.ollamaModel());
        OllamaClient ollamaClient = new OllamaClient(config.ollamaUrl(), config.ollamaModel(), temperature);
        try {
            ollamaClient.ping();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while contacting Ollama");
        }
        return ollamaClient;
    }

    private static void writeResultFile(Config config, ReviewResult result) {
        try {
            Path resultsDir = config.resultsDir().toAbsolutePath().normalize();
            Files.createDirectories(resultsDir);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Path out = resultsDir.resolve("review-" + stamp + ".json");
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), result);
            Log.info("Result written to: " + out);
        } catch (IOException e) {
            Log.error("Failed to write result file: " + e.getMessage());
        }
    }

    private static boolean isGitRepository(Path repoPath) {
        try {
            Process process = new ProcessBuilder(
                    "git", "-C", repoPath.toString(), "rev-parse", "--is-inside-work-tree")
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            process.waitFor();
            return "true".equals(output);
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void printUsage() {
        System.err.println("Usage:");
        System.err.println("  java -jar review-agent.jar <path-to-repository>");
        System.err.println("  java -jar review-agent.jar aggregate --mode java|webtests <path-to-repository>");
        System.err.println("  java -jar review-agent.jar review    --mode java|webtests <path-to-repository>");
        System.err.println("  java -jar review-agent.jar merge     --mode java|webtests <path-to-repository>");
        System.err.println("  java -jar review-agent.jar run       --mode java|webtests <path-to-repository>");
    }
}
