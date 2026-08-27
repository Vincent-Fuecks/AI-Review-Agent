package org.vf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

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
import org.vf.tools.GetCalleesTool;
import org.vf.tools.GetCallersTool;
import org.vf.tools.GetCommitLogTool;
import org.vf.tools.GetFileAtTool;
import org.vf.tools.GetFileDiffTool;
import org.vf.tools.GetFileTool;
import org.vf.tools.GetMethodTool;
import org.vf.tools.GetTestsTool;
import org.vf.tools.GitDiffTool;
import org.vf.tools.SearchCodeTool;
import org.vf.tools.ToolRegistry;
import org.vf.util.Log;
import org.vf.util.RunLog;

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
        registry.register(new GetFileAtTool(repoPath, config.baseBranch()));
        registry.register(new GetMethodTool(repoPath));
        registry.register(new GetTestsTool(repoPath));
        registry.register(new GetCallersTool(repoPath));
        registry.register(new GetCalleesTool(repoPath));
        registry.register(new GetCommitLogTool(repoPath, config.baseBranch()));
        registry.register(new GetFileDiffTool(repoPath, config.baseBranch()));

        RunLog runLog = openRunLog(config, "agentic");
        try {
            logRunStart(runLog, config, repoPath, null);

            AgentLoop loop = new AgentLoop(client, registry, config.maxAgentIterations(),
                    config.maxJsonRetries(), config.maxRepeatedToolCalls(),
                    config.maxConsecutiveToolErrors(), runLog);
            ReviewResult result = loop.run();

            List<Finding> findings = result.findings() == null ? List.of() : result.findings();
            logRunEnd(runLog, findings.size(), result.incomplete(), result.error(), "agentic_loop");

            writeResultFile(config, result);

            if (Boolean.TRUE.equals(result.incomplete())) {
                Log.error("Review incomplete: " + result.error());
            } else if (result.error() != null) {
                Log.error("Review failed: " + result.error());
            }

            Log.info("Findings: " + findings.size());
            for (Finding finding : findings) {
                String location = finding.file() + (finding.line() != null ? ":" + finding.line() : "");
                Log.info("  - [" + finding.severity() + "] " + location + " " + finding.title());
            }

            return result.error() == null && !Boolean.TRUE.equals(result.incomplete()) ? 0 : 1;
        } finally {
            closeRunLog(runLog);
        }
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
        RunLog runLog = openRunLog(config, "chunked");
        try {
            logRunStart(runLog, config, repoPath, mode.id());
            ChunkedReviewPipeline.aggregate(repoPath, mode, aggregationFile);

            LlmClient client = createClient(config, config.reviewTemperature());
            ChunkedReviewPipeline.ReviewRun reviewRun = ChunkedReviewPipeline.review(
                    aggregationFile, mode, chunksDir, config.reviewContextBudgetTokens(),
                    client, projectDir, runLog);

            JsonNode merged = ChunkedReviewPipeline.merge(chunksDir, mode,
                    repoPath.toString(), config.reviewContextBudgetTokens(), mergedFile);
            printMerged(merged);

            long errorChunks = reviewRun.results().stream().filter(r -> r.error() != null).count();
            int chunkErrors = merged.path("chunk_errors").size();
            String error = errorChunks == 0 && chunkErrors == 0
                    ? null
                    : "Chunk errors: " + (errorChunks + chunkErrors);
            logRunEnd(runLog, merged.path("findings").size(), null, error, "merge");
            return error == null ? 0 : 1;
        } catch (IOException e) {
            Log.error(e.getMessage());
            return 1;
        } catch (IllegalArgumentException e) {
            Log.error(e.getMessage());
            return 2;
        } finally {
            closeRunLog(runLog);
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

    private static RunLog openRunLog(Config config, String flow) {
        try {
            Path logDir = config.resultsDir().toAbsolutePath().normalize().resolve("logs");
            return new RunLog(logDir, flow);
        } catch (IOException e) {
            Log.warn("Failed to create run log: " + e.getMessage());
            return null;
        }
    }

    private static void closeRunLog(RunLog runLog) {
        if (runLog != null) {
            runLog.close();
        }
    }

    private static void logRunStart(RunLog runLog, Config config, Path repoPath, String mode) {
        if (runLog == null) {
            return;
        }
        ObjectNode configNode = MAPPER.createObjectNode();
        configNode.put("profile", config.profileName());
        configNode.put("kind", config.kind());
        configNode.put("base_url", config.baseUrl());
        configNode.put("model", config.model());
        if (config.apiKeyEnv() != null) {
            configNode.put("api_key_env", config.apiKeyEnv());
        }
        configNode.put("max_agent_iterations", config.maxAgentIterations());
        configNode.put("max_json_retries", config.maxJsonRetries());
        configNode.put("max_repeated_tool_calls", config.maxRepeatedToolCalls());
        configNode.put("max_consecutive_tool_errors", config.maxConsecutiveToolErrors());
        configNode.put("search_max_hits", config.searchMaxHits());
        configNode.put("review_context_budget_tokens", config.reviewContextBudgetTokens());
        configNode.put("review_temperature", config.reviewTemperature());
        configNode.put("results_dir", config.resultsDir().toString());
        configNode.put("base_branch", config.baseBranch());

        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("repo", repoPath.toString());
        payload.put("profile", config.profileName());
        if (mode != null) {
            payload.put("mode", mode);
        }
        payload.set("config", configNode);
        runLog.event("run_start", mode == null ? "agentic_loop" : null, null, null, payload);
    }

    private static void logRunEnd(RunLog runLog, int findings, Boolean incomplete, String error, String phase) {
        if (runLog == null) {
            return;
        }
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("findings", findings);
        if (incomplete != null) {
            payload.put("incomplete", incomplete);
        }
        if (error != null) {
            payload.put("error", error);
        }
        runLog.event("run_end", phase, null, null, payload);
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
