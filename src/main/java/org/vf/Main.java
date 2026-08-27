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
import org.vf.config.ConfigLoader;
import org.vf.llm.LlmClient;
import org.vf.llm.OllamaClient;
import org.vf.llm.OpenAiCompatibleClient;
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
 * <p>Complete review process (US-002 + US-003, default mode java):</p>
 * <pre>
 * java -jar review-agent.jar [--profile NAME] [--mode java|webtests] &lt;repo&gt;
 * </pre>
 *
 * <p>Agentic diff review (US-001):</p>
 * <pre>
 * java -jar review-agent.jar agentic [--profile NAME] &lt;repo&gt;
 * </pre>
 *
 * <p>All connection settings come from review-agent.toml; API keys are read
 * only from the environment (referenced via api_key_env).</p>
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
        boolean agentic = false;
        String profile = null;
        Mode mode = null;
        Path repoPath = null;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "agentic" -> agentic = true;
                case "--profile" -> {
                    if (i + 1 < args.length) {
                        profile = args[++i];
                    }
                }
                case "--mode" -> {
                    if (i + 1 < args.length) {
                        try {
                            mode = Mode.fromId(args[++i]);
                        } catch (IllegalArgumentException e) {
                            Log.error(e.getMessage());
                            return 2;
                        }
                    }
                }
                default -> {
                    if (repoPath == null) {
                        repoPath = Path.of(arg).toAbsolutePath().normalize();
                    }
                }
            }
        }

        if (repoPath == null || !Files.isDirectory(repoPath)) {
            printUsage();
            return 2;
        }

        Path projectDir = Path.of("").toAbsolutePath().normalize();
        Config config;
        try {
            config = ConfigLoader.load(projectDir, profile);
        } catch (ConfigException e) {
            Log.error(e.getMessage());
            return 2;
        }

        if (agentic) {
            return runAgentic(config, repoPath);
        }
        return runChunkedComplete(config, mode == null ? Mode.JAVA : mode, repoPath, projectDir);
    }

    // ------------------------------------------------------------------
    // US-001 agentic diff review
    // ------------------------------------------------------------------

    private static int runAgentic(Config config, Path repoPath) {
        if (!isGitRepository(repoPath)) {
            Log.error("Path is not a Git repository: " + repoPath);
            return 2;
        }

        Log.info("Starting code review (agentic)");
        Log.info("Repository: " + repoPath);

        LlmClient client;
        try {
            client = createClient(config, 0.0);
        } catch (IOException e) {
            Log.error(e.getMessage());
            return 2;
        }

        ToolRegistry registry = new ToolRegistry();
        registry.register(new GitDiffTool(repoPath, config.baseBranch()));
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
    // US-002 + US-003 complete chunked review process
    // ------------------------------------------------------------------

    private static int runChunkedComplete(Config config, Mode mode, Path repoPath, Path projectDir) {
        Path modeDir = projectDir.resolve(config.resultsDir()).resolve(mode.id()).toAbsolutePath().normalize();
        Path aggregationFile = modeDir.resolve("aggregation.json");
        Path chunksDir = modeDir.resolve("chunks");
        Path mergedFile = modeDir.resolve("merged.json");

        Log.info("Starting review (complete process) mode=" + mode.id() + " repo=" + repoPath);
        try {
            ChunkedReviewPipeline.aggregate(repoPath, mode, aggregationFile);

            LlmClient client = createClient(config, config.reviewTemperature());
            ChunkedReviewPipeline.ReviewRun reviewRun = ChunkedReviewPipeline.review(
                    aggregationFile, mode, chunksDir, config.reviewContextBudgetTokens(),
                    client, projectDir);

            JsonNode merged = ChunkedReviewPipeline.merge(chunksDir, mode,
                    repoPath.toString(), config.reviewContextBudgetTokens(), mergedFile);
            printMerged(merged);

            long errorChunks = reviewRun.results().stream().filter(r -> r.error() != null).count();
            return errorChunks == 0 && merged.path("chunk_errors").size() == 0 ? 0 : 1;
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
        for (JsonNode error : errors) {
            Log.error(error.asText());
        }
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    private static LlmClient createClient(Config config, double temperature) throws IOException {
        if ("openai".equals(config.kind())) {
            Log.info("LLM: profile=" + config.profileName() + " kind=openai model="
                    + config.model() + " baseUrl=" + config.baseUrl());
            return new OpenAiCompatibleClient(config.baseUrl(), config.model(),
                    config.apiKey(), temperature);
        }
        Log.info("Ollama: profile=" + config.profileName() + " " + config.baseUrl()
                + " model=" + config.model());
        OllamaClient ollamaClient = new OllamaClient(config.baseUrl(), config.model(), temperature);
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
        System.err.println("  java -jar review-agent.jar [--profile NAME] [--mode java|webtests] <repo>");
        System.err.println("  java -jar review-agent.jar agentic [--profile NAME] <repo>");
    }
}
