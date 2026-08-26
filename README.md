# KI-Review-Agent

An agentic code review tool that reviews a local Git repository with a locally
hosted **Ollama** model (or a company-internal Ollama endpoint). Instead of
dumping the whole repository into the prompt, the agent gives the model tools
(`get_git_diff`, `get_file`, `search_code`) and lets the model decide itself
which context it needs — or, in the context-minimal mode, it pre-aggregates the
files and reviews them in budgeted chunks with a fresh context per chunk.

This keeps the prompt small — which matters when you run a local model with a
limited context window.

> Requirements: `US/US-001.txt` (agentic review), `US/002.md` (context-minimal
> chunked review), `US/003.md` (profiles, secrets, file-access security).
> Coding-agent guidelines for this repository: `AGENTS.md`

---

## Table of contents

1. [How it works](#how-it-works)
2. [Prerequisites](#prerequisites)
3. [Quick start](#quick-start)
4. [Configuration](#configuration)
5. [Command line](#command-line)
6. [Output](#output)
7. [Project structure](#project-structure)
8. [Step-by-step implementation guide](#step-by-step-implementation-guide)
9. [Testing](#testing)
10. [Using it at your company](#using-it-at-your-company)
11. [Out of scope](#out-of-scope)

---

## How it works

Two review modes share the same code base:

**1. Complete chunked review (default, US-002 + US-003)**

```
aggregate all *.java (or *WebTest.java) files
   → sort/bundle into chunks that fit the token budget
   → review each chunk with a fresh context (single LLM call, no tools)
   → merge the chunk results into one JSON
```

The model receives only: system prompt + mode-specific knowledge
(`docs/JAVA.md` / `docs/WEBTESTS.md`) + the chunk files. No skills, no tools,
no AGENTS.md in the review context.

**2. Agentic diff review (US-001)**

```
java -jar review-agent.jar agentic <repo>
```

The model receives tools (`get_git_diff`, `get_file`, `search_code`) and decides
itself what to fetch. The loop is hardened against model errors (JSON retries,
repeated-tool-call detection, tool-error aborts).

---

## Prerequisites

| Tool | Version | Purpose |
|------|---------|---------|
| Java (JDK, with `javac`) | 17 or 21 | Build and run |
| Gradle | 9.5 (wrapper included) | Build |
| Git | any recent | Repository access |
| Ollama | any recent | Local model (for the `local` profile) |

> The jar contains Java 17 bytecode, so it runs on both Java 17 and Java 21.
> To build you need a **full JDK** (with `javac`). On this machine
> `/usr/lib/jvm/java-17-openjdk-amd64` is JRE-only — use:
>
> ```bash
> export JAVA_HOME=/home/vincent/.jdks/jbr-17.0.12
> ```

### Install Ollama and pull a model

```bash
curl -fsSL https://ollama.com/install.sh | sh
ollama serve                       # listens on http://localhost:11434
ollama pull qwen3:8b               # a model with tool support
```

Check that the model supports tools:

```bash
curl http://localhost:11434/api/tags
# "capabilities": ["completion", "tools", ...]  ← "tools" required for the agentic mode
```

> The context-minimal chunked mode does not need tool support — the model only
> has to return JSON.

---

## Quick start

```bash
cd /path/to/KI-Review-Agent
export JAVA_HOME=/home/vincent/.jdks/jbr-17.0.12   # or any JDK 17/21

# 1. Build (runs all tests and creates the fat jar)
./gradlew test jar

# 2. Run the complete review process (default mode java, default profile local)
java -jar build/libs/review-agent.jar --mode java /path/to/repository
```

The result is written to `results/java/merged.json` (chunked mode) or
`results/review-<timestamp>.json` (agentic mode).

Example console output:

```
[INFO] Starting review (complete process) mode=java repo=/path/to/repository
[INFO] Aggregation: 6 files -> results/java/aggregation.json
[INFO] Ollama: profile=local http://localhost:11434 model=qwen3:1.7b-q4_K_M
[INFO] Review: 6 files, 1 chunks, 0 skipped (budget 8000 tokens, overhead 594 tokens)
[AGENT] Reviewing chunk 1/1 (6 files, fresh context)
[INFO] Merge: 9 findings -> results/java/merged.json
[INFO] Findings: 9
[INFO]   - [HIGH] src/main/java/com/store/model/ShoppingCart.java:56 Discounts can create ...
```

---

## Configuration

All configuration comes from **`review-agent.toml`** (single source, US-003).
API keys are **never** stored there — the file only references the environment
variable that holds the key.

```toml
# Global settings
max_agent_iterations = 10
max_json_retries = 2
max_repeated_tool_calls = 3
max_consecutive_tool_errors = 3
search_max_hits = 20
review_context_budget_tokens = 8000
review_temperature = 0.8
results_dir = "results"

# Local Ollama (native /api/chat)
[[profiles]]
name = "local"
kind = "ollama"
base_url = "http://localhost:11434"
model = "qwen3:1.7b-q4_K_M"

# Company-internal Ollama (OpenAI-compatible /v1/chat/completions)
[[profiles]]
name = "company"
kind = "openai"
base_url = "https://ollama.company.internal"
model = "company-review-model"
api_key_env = "COMPANY_OLLAMA_API_KEY"
```

| Setting | Default | Description |
|---------|---------|-------------|
| `max_agent_iterations` | `10` | Agent loop limit |
| `max_json_retries` | `2` | How often the model may correct invalid JSON |
| `max_repeated_tool_calls` | `3` | Identical tool calls before abort |
| `max_consecutive_tool_errors` | `3` | Failed tool calls in a row before abort |
| `search_max_hits` | `20` | Max `search_code` results |
| `review_context_budget_tokens` | `8000` | Token budget per chunk (chars ÷ 4) |
| `review_temperature` | `0.8` | Chunk review temperature |
| `results_dir` | `results` | Result directory |
| `[[profiles]]` | `local` | `name`, `kind` (`ollama`/`openai`), `base_url`, `model`, `api_key_env` |

### Secrets

- API keys are read **only** from the environment, via the variable named in
  `api_key_env` (e.g. `COMPANY_OLLAMA_API_KEY`).
- A local, git-ignored `.env` file is loaded additionally; real OS environment
  variables win.

```bash
# .env (git-ignored — never commit this file)
COMPANY_OLLAMA_API_KEY=sk-...
```

- `.env`, `*.pem`, `*.key`, `*.p12` are git-ignored; no API key lives in the
  repository.
- Profile selection: `--profile <name>` (CLI) or `REVIEW_PROFILE` (env);
  default is `local`.

---

## Command line

```bash
# Complete chunked review process (default)
java -jar build/libs/review-agent.jar [--profile NAME] [--mode java|webtests] <repo>

# Agentic diff review (US-001)
java -jar build/libs/review-agent.jar agentic [--profile NAME] <repo>
```

Exit codes: `0` success · `1` review failed/incomplete · `2` usage/config/repo error.

---

## Output

**Chunked mode** writes per-mode files under `results/<mode>/`:

- `aggregation.json` — collected files
- `chunks/plan.json` — chunk plan (incl. skipped files)
- `chunks/chunk-NNN.json` — per-chunk findings or error
- `merged.json` — final result:

```json
{
  "mode": "java",
  "repo": "/path/to/repository",
  "files_reviewed": ["src/main/java/Example.java"],
  "files_skipped": [],
  "findings": [
    {
      "severity": "HIGH",
      "file": "src/main/java/Example.java",
      "line": 42,
      "title": "Possible NullPointerException",
      "description": "The value can be null at this point.",
      "recommendation": "Validate before use."
    }
  ],
  "chunk_errors": []
}
```

- `severity` is `HIGH`, `MEDIUM` or `LOW`; `line` is optional.
- Files that don't fit into the context budget are not reviewed and are reported
  as a `HIGH` finding (`files_skipped`).
- No findings → `"findings": []`.

**Agentic mode** writes `results/review-<timestamp>.json` with the same
`{"findings": [...]}` shape.

---

## Project structure

```
src/main/java/org/vf/
├── Main.java                     # CLI entry (complete process + agentic)
├── agent/AgentLoop.java          # hardened agentic loop
├── chunked/                      # US-002 pipeline
│   ├── Mode.java                 # JAVA / WEBTESTS
│   ├── Aggregator.java           # collects matching files
│   ├── TokenEstimator.java       # tokens ≈ chars/4
│   ├── Chunker.java              # budgeted chunking, no file splitting
│   ├── ChunkedPrompt.java        # system + docs + chunk files
│   ├── ChunkReviewRunner.java    # one fresh LLM call per chunk
│   ├── Merger.java               # dedup, sort, skipped files, chunk errors
│   └── ChunkedReviewPipeline.java# aggregate → review → merge (disk-based)
├── llm/
│   ├── LlmClient.java            # LLM abstraction
│   ├── ChatMessage/ChatResponse/ToolCall.java
│   ├── OllamaClient.java         # native /api/chat (kind = ollama)
│   └── OpenAiCompatibleClient.java # /v1/chat/completions (kind = openai)
├── tools/
│   ├── Tool.java, ToolRegistry.java
│   ├── GitDiffTool.java          # get_git_diff
│   ├── GetFileTool.java          # get_file (path-safe, sensitive-file-safe)
│   ├── SearchCodeTool.java       # search_code (case-insensitive substring)
│   └── SensitiveFileFilter.java  # blocks .env, *.pem, *.key, *.p12, ...
├── prompt/Prompt.java            # English system prompt + JSON contract
├── parser/ReviewParser.java      # JSON extraction + validation
├── model/                        # Finding, ReviewResult, Severity
├── config/
│   ├── Profile.java              # one [[profiles]] entry
│   ├── ConfigLoader.java         # reads review-agent.toml
│   ├── EnvLoader.java            # OS env + gitignored .env
│   └── Config.java               # resolved configuration
└── util/
    ├── Log.java                  # [INFO]/[AGENT]/[WARN]/[ERROR]
    └── SecretRedactor.java       # masks sk-… keys / Bearer tokens
```

---

## Step-by-step implementation guide

### Step 1 — Project setup

Gradle project with `java` + `application`, compiled to Java 17 bytecode with
whatever JDK (17 or 21) runs Gradle:

```kotlin
import org.gradle.api.tasks.compile.JavaCompile

plugins {
    id("java")
    application
}

repositories { mavenCentral() }

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

application { mainClass = "org.vf.Main" }

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    implementation("org.tomlj:tomlj:1.1.1")
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--add-modules", "jdk.httpserver")
}

tasks.jar {
    manifest { attributes["Main-Class"] = "org.vf.Main" }
    archiveFileName = "review-agent.jar"
    from(configurations.runtimeClasspath.map { files ->
        files.map { if (it.isDirectory) it else zipTree(it) }
    })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
```

### Step 2 — Configuration (US-003)

- `review-agent.toml` is the single source of settings and profiles.
- `ConfigLoader` parses the TOML (tomlj), validates `[[profiles]]`
  (`name`, `kind`, `base_url`, `model`, `api_key_env`), warns about unused
  fields like `api_key`, and resolves the selected profile.
- `EnvLoader` merges OS environment with a gitignored `.env` (OS wins).
- API keys are only resolved from `api_key_env` — missing key = clear error,
  exit code 2.

### Step 3 — LLM clients

- `OllamaClient` — native `POST {base_url}/api/chat`, tools in OpenAI function
  format, `tool_name` on tool results. Used for `kind = "ollama"`.
- `OpenAiCompatibleClient` — `POST {base_url}/v1/chat/completions` with
  `Authorization: Bearer <key>` (only when a key is configured). Used for
  `kind = "openai"` (company endpoint).

### Step 4 — Tools and security

- `Tool` interface: `name()`, `description()`, `parametersSchema()`, `execute()`.
- `ToolRegistry` — the loop only knows the registry, never individual tools.
- `GetFileTool` — repo-relative only; rejects absolute paths, `..` traversal,
  symlink escapes, directories, and sensitive files (`.env`, `*.pem`, `*.key`,
  `*.p12`, `review-agent.toml`, …).
- `SearchCodeTool` — case-insensitive substring search, skips `.git`/build dirs,
  binary files and sensitive files, capped at `search_max_hits`.
- `SecretRedactor` — masks `sk-…` keys and Bearer tokens before anything is
  logged or sent to the model.
- `AgentLoop` logs `[SECURITY] …` whenever the model calls an unknown tool or a
  tool call is rejected.

### Step 5 — Review parser

`ReviewParser.parse(output)` extracts JSON from markdown fences or raw text,
repairs trailing commas, validates every field against the Java model, accepts
`line` as a numeric string, and never trusts the model blindly.

### Step 6 — Agent loop (US-001)

Single loop with hardening: system prompt + tools → LLM → execute tool calls →
feed results back → repeat until final JSON or limits. Includes JSON correction
retries, repeated-tool-call detection, consecutive tool-error aborts, and
transient IO retries.

### Step 7 — Chunked pipeline (US-002)

`Aggregator` → `Chunker` (token budget, files never split, oversized files are
skipped and reported as HIGH findings) → `ChunkReviewRunner` (one fresh LLM
call per chunk with system + `docs/...` + files) → `Merger` (exact dedup by
file+line+title, severity sort, chunk errors collected).

### Step 8 — CLI

```bash
java -jar review-agent.jar [--profile NAME] [--mode java|webtests] <repo>
java -jar review-agent.jar agentic [--profile NAME] <repo>
```

The default command runs the complete chunked process (aggregate → review →
merge); `agentic` runs the US-001 diff review.

---

## Testing

90 JUnit 5 tests, `0` failures. Coverage highlights:

| Area | Tests |
|------|-------|
| `ConfigLoader` | profile loading, defaults, CLI/env selection, missing key, unknown profile, invalid kind, literal `api_key` ignored |
| `EnvLoader` | `.env` parsing, OS wins, quotes, comments |
| `OllamaClient` / `OpenAiCompatibleClient` | mock HTTP server: request format, tool calls, auth header, error statuses |
| `AgentLoop` | tool execution, JSON retries, repeated-call abort, tool-error abort, IO retry |
| `GetFileTool` / `SearchCodeTool` | traversal, symlink, sensitive files, max hits, binary skip |
| `ReviewParser` | fences, multiple objects, trailing commas, severity validation, `line` as string |
| `Chunker` / `Aggregator` / `Merger` / pipeline | budget, oversized skip, dedup/sort, empty mode |

Run them:

```bash
./gradlew test
```

> End-to-end reviews with the local dummy model are slow and unreliable — for
> verification it is enough to check that the model endpoint is reachable.

---

## Using it at your company

### 1. Local profile

Point `local` at your developer machine or a central Ollama server:

```toml
[[profiles]]
name = "local"
kind = "ollama"
base_url = "http://ollama-server:11434"
model = "<company-approved-model>"
```

### 2. Company profile (with API key)

For the company-internal endpoint (OpenAI-compatible `/v1/chat/completions`):

```toml
[[profiles]]
name = "company"
kind = "openai"
base_url = "https://ollama.company.internal"
model = "company-review-model"
api_key_env = "COMPANY_OLLAMA_API_KEY"
```

Set the key only in the environment or in the gitignored `.env`:

```bash
export COMPANY_OLLAMA_API_KEY=sk-...
# or: echo "COMPANY_OLLAMA_API_KEY=sk-..." >> .env   (never commit)
```

Run:

```bash
java -jar build/libs/review-agent.jar --profile company --mode java /path/to/repo
```

### 3. Data protection

- All code stays on the machines you point the agent at; the agent only talks
  to the configured `base_url`.
- API keys never appear in `review-agent.toml`, logs, tool results, or the
  repository.
- Sensitive files (`.env`, `*.pem`, `*.key`, `*.p12`, the agent's own config)
  are blocked from `get_file`/`search_code`; secret-looking values are redacted
  before they reach the model.
- Unknown tools and rejected tool calls are logged as `[SECURITY]` events.

---

## Out of scope

- GitHub/GitLab integration, automatic PR comments
- Vector database / embeddings / RAG
- AST-based analysis, call graphs
- Multi-agent systems, MCP, LangGraph/Spring AI
- Secret managers (Vault etc.) — environment variables suffice for V0
- Fine-tuning, persistent agent memory, Web UI, automatic code changes
