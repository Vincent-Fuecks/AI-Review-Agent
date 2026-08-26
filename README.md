# KI-Review-Agent

An agentic code review prototype that reviews changes in a local Git repository with a
**locally hosted Ollama model**. Instead of dumping the whole repository into the prompt,
the agent gives the model tools (`get_git_diff`, `get_file`, `search_code`) and lets the
model decide itself which context it needs.

This keeps the prompt small — which matters when you run a local model with a limited
context window.

> Requirements source: `US/US-001.txt`
> Coding-agent guidelines for this repository: `AGENTS.md`

---

## Table of contents

1. [How it works](#how-it-works)
2. [Prerequisites](#prerequisites)
3. [Quick start](#quick-start)
4. [Configuration](#configuration)
5. [Output](#output)
6. [Project structure](#project-structure)
7. [Step-by-step implementation guide](#step-by-step-implementation-guide)
8. [Testing](#testing)
9. [Running with DeepSeek (optional)](#running-with-deepseek-optional)
10. [Using it at your company](#using-it-at-your-company)
11. [Out of scope](#out-of-scope)

---

## How it works

```
START
  │
  ▼
LLM call (system prompt + tool definitions)
  │
  ▼
Tool call? ──Yes──▶ execute tool ──▶ tool result ──▶ next LLM call
  │
  No
  ▼
Final answer (JSON) ──▶ validate against Java model ──▶ write result file
```

1. The agent receives only a **system prompt** and the **tool definitions** — never the
   full repository (AC15).
2. The model decides which tools to call, e.g.:
   `get_git_diff()` → `get_file("PaymentService.java")` → `search_code("processPayment")`.
3. Every tool result is appended to the conversation, so the model builds up context
   step by step (AC16).
4. The loop runs until the model returns a final answer or `MAX_AGENT_ITERATIONS` is
   reached (AC10/AC11).
5. The final answer must be valid JSON; it is validated against the Java model before
   being written to disk (AC13/AC14).

---

## Prerequisites

| Tool | Version | Purpose |
|------|---------|---------|
| Java (JDK) | 17 | Build and run the agent |
| Gradle | 9.5 (wrapper included) | Build |
| Git | any recent | Repository access (`git diff`, changed files) |
| Ollama | any recent | Local LLM service |

> **Important:** make sure `java -version` reports Java 17. If your system default is
> older, export `JAVA_HOME` explicitly:
>
> ```bash
> export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
> ```

### Install Ollama and pull a model

```bash
# Linux
curl -fsSL https://ollama.com/install.sh | sh

# Start the service (it listens on http://localhost:11434)
ollama serve

# Pull a model that supports tool/function calling
ollama pull qwen3:8b        # example — use the model your company approved
```

Check that the model supports tools:

```bash
curl http://localhost:11434/api/tags
# "capabilities": ["completion", "tools", ...]  ← "tools" is required
```

> **Model advice:** the agent needs a model that can actually emit tool calls. Very small
> models (e.g. `qwen3:1.7b`) often fail to call tools reliably. For real reviews use a
> 7B+ model with tool support (the US targets a 20 GB-class model).

---

## Quick start

```bash
cd /path/to/KI-Review-Agent

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # adjust to your JDK 17

# 1. Build (runs all tests and creates the fat jar)
./gradlew test jar

# 2. Run a review against a local Git repository
OLLAMA_MODEL=qwen3:8b \
  java -jar build/libs/review-agent.jar /path/to/company/repository
```

The review result is written to `results/review-<timestamp>.json`.

Example output on the console:

```
[INFO] Starting code review
[INFO] Repository: /path/to/repository
[INFO] Ollama: http://localhost:11434 model=qwen3:8b
[AGENT] Calling tool: get_git_diff
        args={}
[AGENT] Calling tool: get_file
        args={"path":"src/main/java/PaymentService.java"}
[AGENT] Calling tool: search_code
        args={"query":"processPayment"}
[AGENT] Final review generated
[INFO] Result written to: results/review-20260826-203958.json
[INFO] Findings: 2
[INFO]   - [HIGH] src/main/java/PaymentService.java:42 Possible NullPointerException
```

Exit codes:

| Code | Meaning |
|------|---------|
| `0` | Review finished and the JSON was valid |
| `1` | Review failed or was incomplete (e.g. invalid JSON, iteration limit) |
| `2` | Usage/config/repository error (missing args, not a Git repo, Ollama unreachable, missing `OLLAMA_MODEL`) |

---

## Configuration

All configuration is done with environment variables. The model is **never hardcoded**.

| Variable | Default | Description |
|----------|---------|-------------|
| `LLM_PROVIDER` | `ollama` | `ollama` (default) or `deepseek` |
| `OLLAMA_URL` | `http://localhost:11434` | Ollama endpoint — can point to a company Ollama server |
| `OLLAMA_MODEL` | — (required for ollama) | Model name, e.g. `qwen3:8b` |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | Only for `LLM_PROVIDER=deepseek` |
| `DEEPSEEK_API_KEY` | falls back to `API_KEY` | Only for `LLM_PROVIDER=deepseek` |
| `DEEPSEEK_MODEL` | `deepseek-v4-pro` | Only for `LLM_PROVIDER=deepseek` |
| `MAX_AGENT_ITERATIONS` | `10` | Max model/tool rounds; prevents endless loops |
| `SEARCH_MAX_HITS` | `20` | Max `search_code` results |
| `RESULTS_DIR` | `results` | Directory for result JSON files |

---

## Output

Each run writes one JSON file to `RESULTS_DIR`:

```json
{
  "findings": [
    {
      "severity": "HIGH",
      "file": "src/main/java/PaymentService.java",
      "line": 42,
      "title": "Possible NullPointerException",
      "description": "The customer can be null at this point.",
      "recommendation": "Validate the customer before accessing it."
    }
  ]
}
```

- `severity` is one of `HIGH`, `MEDIUM`, `LOW`.
- `line` is optional (some findings don't have a single line).
- No issues found → `{"findings":[]}`.
- Invalid model output → the run fails with a clean error and a result file containing
  an `error` field (the model is never trusted blindly).
- Iteration limit reached → result file with `"incomplete": true` and an explanatory
  `error` field.

---

## Project structure

```
src/main/java/org/vf/
├── Main.java                 # CLI entry: java -jar review-agent.jar <repo>
├── agent/
│   └── AgentLoop.java        # the agentic loop (LLM ⇄ tools)
├── llm/
│   ├── LlmClient.java        # LLM abstraction (testable with fakes)
│   ├── ChatMessage.java      # message records (system/user/assistant/tool)
│   ├── ChatResponse.java
│   ├── ToolCall.java
│   ├── OllamaClient.java     # Ollama native /api/chat
│   └── DeepSeekClient.java   # OpenAI-compatible /chat/completions
├── tools/
│   ├── Tool.java             # tool interface
│   ├── ToolRegistry.java     # registry — tools are never hard-wired into the loop
│   ├── GitDiffTool.java      # get_git_diff(): git diff HEAD~1 HEAD + changed files
│   ├── GetFileTool.java      # get_file(path): safe file access inside the repo
│   └── SearchCodeTool.java   # search_code(query): case-insensitive substring search
├── prompt/
│   └── Prompt.java           # English system prompt + JSON output contract
├── parser/
│   └── ReviewParser.java     # JSON extraction + validation against the Java model
├── model/
│   ├── Finding.java
│   ├── ReviewResult.java
│   └── Severity.java         # HIGH, MEDIUM, LOW
├── config/
│   └── Config.java           # env-based configuration
└── util/
    └── Log.java              # [INFO] / [AGENT] / [ERROR] console logging
```

---

## Step-by-step implementation guide

This section describes how to build the agent from scratch — useful as a reference for
your company, and as a map when you extend it.

### Step 1 — Project setup (Gradle, Java 17)

Create a Gradle project with:

- `java` and `application` plugins
- Java 17 toolchain
- Jackson for JSON
- a fat-jar configuration so `java -jar review-agent.jar <repo>` works

`build.gradle.kts` (complete):

```kotlin
plugins {
    id("java")
    application
}

group = "org.vf"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

application {
    mainClass = "org.vf.Main"
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--add-modules", "jdk.httpserver")
}

tasks.compileTestJava {
    options.compilerArgs.add("--add-modules=jdk.httpserver")
}

// Self-contained jar so AC01 works: java -jar review-agent.jar <repo>
tasks.jar {
    manifest {
        attributes["Main-Class"] = "org.vf.Main"
    }
    archiveFileName = "review-agent.jar"
    from(configurations.runtimeClasspath.map { files ->
        files.map { if (it.isDirectory) it else zipTree(it) }
    })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
```

### Step 2 — Data model

Define the structured review output first, because everything else depends on it:

- `Severity` — enum `HIGH`, `MEDIUM`, `LOW`
- `Finding` — record: `severity`, `file`, `line` (nullable), `title`, `description`,
  `recommendation`
- `ReviewResult` — record: `findings` (list), `incomplete` (nullable), `error`
  (nullable), annotated with `@JsonInclude(NON_NULL)` so an empty result serializes to
  exactly `{"findings":[]}`

### Step 3 — Configuration

Implement `Config` reading the environment:

- `OLLAMA_URL` (default `http://localhost:11434`)
- `OLLAMA_MODEL` (**required** for the Ollama provider — never hardcode the model)
- `MAX_AGENT_ITERATIONS` (default 10)
- `SEARCH_MAX_HITS` (default 20)
- `RESULTS_DIR` (default `results`)
- Optional DeepSeek provider fields

Fail fast with a clear message when required values are missing.

### Step 4 — Tool abstraction

Define the `Tool` interface:

```java
public interface Tool {
    String name();
    String description();
    JsonNode parametersSchema();              // JSON schema for the LLM tool definition
    JsonNode execute(JsonNode arguments) throws ToolException;
}
```

Add `ToolRegistry` — a map from tool name to tool. The agent loop only knows the
registry, never individual tool classes. This is how you add tools later
(`get_method`, `get_callers`, `get_tests`, …) without touching the loop.

### Step 5 — Implement the three tools

**`GitDiffTool` (`get_git_diff`)**
- Runs `git -C <repo> diff HEAD~1 HEAD` and `git diff HEAD~1 HEAD --name-only`.
- Returns `{"changed_files": [...], "diff": "..."}`.
- No parameters.

**`GetFileTool` (`get_file`)**
- Parameter: `path` (repo-relative).
- Security rules (do not weaken these):
  - reject absolute paths
  - reject `..` traversal — `resolve(path).normalize()` must stay inside the repo root
  - resolve symlinks (`toRealPath()`) and reject anything that escapes the repo
  - reject directories
  - missing files return a clean `{"error": "File not found: ..."}` instead of crashing

**`SearchCodeTool` (`search_code`)**
- Parameter: `query`.
- Case-insensitive substring search over text files.
- Skips `.git`, build dirs, hidden dirs and binary files.
- Returns at most `SEARCH_MAX_HITS` hits as `file:line` + line content.

### Step 6 — LLM client

Define `LlmClient` (interface), `ChatMessage`, `ChatResponse`, and `ToolCall`
records, then implement `OllamaClient` against the native Ollama API:

- Endpoint: `POST {OLLAMA_URL}/api/chat`
- Body: `model`, `stream: false`, `messages`, `tools` (OpenAI-style function
  definitions), `options.temperature = 0`
- Parse `message.content` and `message.tool_calls[].function.{name,arguments}`
- Tool results are sent back as `role: "tool"` messages with `tool_name`
- Add a `ping()` (`GET /api/tags`) so an unreachable Ollama produces a clear
  early error

The `LlmClient` interface is what makes the agent loop unit-testable with a fake.

### Step 7 — System prompt

`Prompt.system()` must contain:

- the role ("code review agent for a local Git repository")
- the tool list and the workflow (call `get_git_diff` first)
- the list of problem classes to look for (functional errors, null handling, missing
  validation, security, error handling, edge cases, concurrency, missing tests)
- "Do NOT report pure style or formatting issues"
- the exact JSON output contract with severity values

### Step 8 — Review parser

`ReviewParser.parse(String modelOutput)`:

1. Extract the JSON object (first `{` … last `}`) — tolerates markdown fences/text.
2. Parse with Jackson.
3. Validate against the model:
   - `findings` must be an array
   - every finding needs a valid `severity`, non-empty `file`, `title`,
     `description`, `recommendation`
   - `line` is optional, but if present must be a non-negative integer
4. Throw a `ParseException` with a precise message on any violation.

Never trust the model blindly — this is AC14.

### Step 9 — Agent loop

`AgentLoop`:

```
messages = [system prompt, user("Start by calling get_git_diff")]
for iteration in 1..MAX_AGENT_ITERATIONS:
    response = client.chat(messages, tools)
    append assistant message (incl. tool_calls)
    if response has tool_calls:
        for each call:
            log "[AGENT] Calling tool: <name>"
            result = registry.execute(call) or {"error": ...}
            append tool result message (tool_name / tool_call_id)
    else:
        return ReviewParser.parse(response.content)
return incomplete result ("Maximum iterations reached")
```

### Step 10 — Main CLI

`Main`:

1. Validate the argument: path exists and is a Git repository (`git rev-parse
   --is-inside-work-tree`), otherwise exit 2 with a clear error.
2. Load `Config` (missing `OLLAMA_MODEL` → exit 2).
3. Choose the LLM client (`ollama` or `deepseek`); ping Ollama when applicable.
4. Register the three tools in the `ToolRegistry`.
5. Run `AgentLoop`.
6. Write `ReviewResult` to `RESULTS_DIR/review-<timestamp>.json`.
7. Print findings summary; exit 0/1 accordingly.

### Step 11 — Build and test

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew test jar
ls build/libs/review-agent.jar
```

### Step 12 — Run the review

```bash
OLLAMA_MODEL=<your-model> \
  java -jar build/libs/review-agent.jar /path/to/repository
```

That's the complete V0 implementation. Each step maps to a package in
`src/main/java/org/vf/` — see [Project structure](#project-structure).

---

## Testing

52 JUnit 5 tests cover all functionality:

| Area | What is tested |
|------|----------------|
| `GetFileTool` | read inside repo, missing file, `..` traversal, absolute paths, symlink escape, directories |
| `SearchCodeTool` | case-insensitive substring, max-hits cap, `.git` and binary skipping, missing query |
| `GitDiffTool` | real temporary Git repository, diff + changed files |
| `OllamaClient` | mock HTTP server: request format, tool-call parsing, ping, error statuses |
| `DeepSeekClient` | mock HTTP server: OpenAI format, `tool_call_id`, auth header, tool calls, errors |
| `AgentLoop` | tool execution, final answer, invalid JSON, unknown tool, iteration limit |
| `ReviewParser` | valid/empty/fenced JSON, invalid severity, missing fields, non-JSON output |
| `ReviewResult` | exact AC13 JSON shape, empty findings, null omission |
| `Config` | defaults, overrides, provider selection, key fallback, validation errors |
| `Prompt` | tool names and JSON contract present |

Run them with:

```bash
./gradlew test
```

---

## Running with DeepSeek (optional)

For development/verification you can also run the agent with the DeepSeek API
(OpenAI-compatible). This is useful because a capable cloud model reliably emits tool
calls, which exercises the full agent loop.

```bash
LLM_PROVIDER=deepseek \
DEEPSEEK_API_KEY=sk-... \
  java -jar build/libs/review-agent.jar /path/to/repository
```

`DEEPSEEK_MODEL` defaults to `deepseek-v4-pro`; `DEEPSEEK_API_KEY` falls back to
`API_KEY` if set.

---

## Using it at your company

This section is about operating the agent with your **local Ollama model** — no code
leaves your infrastructure.

### 1. Central Ollama server (recommended)

Run Ollama once on a server your developers can reach:

```bash
# on the Ollama server
ollama serve            # listens on :11434
ollama pull <company-approved-model>
```

Then developers only configure the URL:

```bash
OLLAMA_URL=http://ollama-server:11434 \
OLLAMA_MODEL=<company-approved-model> \
  java -jar build/libs/review-agent.jar /path/to/repository
```

> Open the firewall for `11434` only inside the company network. Add TLS/reverse
> proxy (e.g. nginx) if it must be reachable beyond one subnet.

### 2. Choosing a model

The model **must support function/tool calling** (check `/api/tags` for the `tools`
capability) and should be strong enough to actually use the tools. Recommendations:

- Start with a 7B–14B instruction/chat model with tool support.
- Validate on 5–10 real PRs using the A/B/C comparison from the US:
  - **A** — only the diff (baseline)
  - **B** — diff + complete changed code
  - **C** — agent + tools (this PoC)
- If C produces fewer false positives and more real findings, the agentic approach
  pays off with your model.

### 3. Example: review a service repository

```bash
cd /path/to/KI-Review-Agent
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export OLLAMA_URL=http://localhost:11434
export OLLAMA_MODEL=qwen3:8b

./gradlew test jar

java -jar build/libs/review-agent.jar /path/to/service-repo
cat results/review-*.json
```

### 4. Data protection notes

- All code stays on the machines you point the agent at — the agent reads local Git
  repos and talks only to the configured `OLLAMA_URL`.
- The console log and result files contain repository file paths and review findings,
  but **no secrets or credentials** are logged.
- `results/` is git-ignored by default; treat result files as internal artifacts.

### 5. CI integration (possible next step)

The CLI exit codes make it scriptable:

```bash
java -jar review-agent.jar "$REPO" || echo "Review failed — see results/"
```

A later iteration could post the result JSON into your PR tooling — deliberately out
of scope for V0.

---

## Out of scope

From the user story (V0):

- GitHub/GitLab integration, automatic PR comments
- Vector database / embeddings / RAG
- AST-based analysis, call graphs
- Multi-agent systems, MCP, LangGraph/Spring AI
- Fine-tuning, persistent agent memory
- Web UI, automatic code changes

These are reasonable follow-ups but would bloat the proof of concept.
