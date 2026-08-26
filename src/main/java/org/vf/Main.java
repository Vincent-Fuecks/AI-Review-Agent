package org.vf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.vf.agent.AgentLoop;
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
 * Entry point (AC01): java -jar review-agent.jar &lt;path-to-repository&gt;
 */
public final class Main {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private Main() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: java -jar review-agent.jar <path-to-repository>");
            System.exit(2);
        }

        Path repoPath = Path.of(args[0]).toAbsolutePath().normalize();
        if (!Files.isDirectory(repoPath)) {
            Log.error("Repository not found: " + repoPath);
            System.exit(2);
        }
        if (!isGitRepository(repoPath)) {
            Log.error("Path is not a Git repository: " + repoPath);
            System.exit(2);
        }

        Config config;
        try {
            config = Config.fromEnv();
        } catch (ConfigException e) {
            Log.error(e.getMessage());
            System.exit(2);
            return;
        }

        Log.info("Starting code review");
        Log.info("Repository: " + repoPath);

        LlmClient client;
        if ("deepseek".equals(config.llmProvider())) {
            Log.info("LLM: deepseek model=" + config.deepSeekModel()
                    + " baseUrl=" + config.deepSeekBaseUrl());
            client = new DeepSeekClient(config.deepSeekBaseUrl(), config.deepSeekModel(),
                    config.deepSeekApiKey());
        } else {
            Log.info("Ollama: " + config.ollamaUrl() + " model=" + config.ollamaModel());
            OllamaClient ollamaClient = new OllamaClient(config.ollamaUrl(), config.ollamaModel());
            try {
                ollamaClient.ping();
            } catch (IOException e) {
                Log.error(e.getMessage());
                System.exit(2);
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.error("Interrupted while contacting Ollama");
                System.exit(2);
                return;
            }
            client = ollamaClient;
        }

        ToolRegistry registry = new ToolRegistry();
        registry.register(new GitDiffTool(repoPath));
        registry.register(new GetFileTool(repoPath));
        registry.register(new SearchCodeTool(repoPath, config.searchMaxHits()));

        AgentLoop loop = new AgentLoop(client, registry, config.maxAgentIterations());
        ReviewResult result = loop.run();

        writeResultFile(config, result);

        if (Boolean.TRUE.equals(result.incomplete())) {
            Log.error("Review incomplete: " + result.error());
        } else if (result.error() != null) {
            Log.error("Review failed: " + result.error());
        }

        List<Finding> findings = result.findings() == null ? java.util.List.of() : result.findings();
        Log.info("Findings: " + findings.size());
        for (Finding finding : findings) {
            String location = finding.file() + (finding.line() != null ? ":" + finding.line() : "");
            Log.info("  - [" + finding.severity() + "] " + location + " " + finding.title());
        }

        boolean success = result.error() == null && !Boolean.TRUE.equals(result.incomplete());
        System.exit(success ? 0 : 1);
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
}
