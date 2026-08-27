# KI-Review-Agent

An agentic code review tool that reviews a local Git repository with an LLM —
a locally hosted **Ollama** model, a company-internal OpenAI-compatible
endpoint, or **DeepSeek**. Instead of dumping the whole repository into the
prompt, the agent gives the model tools and lets the model decide itself which
context it needs — or, in the context-minimal mode, it pre-aggregates the files
and reviews them in budgeted chunks with a fresh context per chunk.

This keeps the prompt small — which matters when you run a local model with a
limited context window.

> Requirements: `US/US-001.txt` (agentic review), `US/002.md` (context-minimal
> chunked review), `US/003.md` (profiles, secrets, file-access security),
> `US/005.md` (feature-branch diff), `US/006.md` (tool-call feedback),
> `US/007.md` (branch-vs-master test + gold standard), `US/008.md` (NDJSON run
> log), `US/009.md` (additional review tools).
> Coding-agent guidelines for this repository: `AGENTS.md`

---

## Table of contents

1. [How it works](#how-it-works)
2. [Prerequisites](#prerequisites)
3. [Quick start](#quick-start)
4. [Command line & input parameters](#command-line--input-parameters)
5. [Configuration](#configuration)
6. [Output](#output)
7. [Project structure](#project-structure)
8. [Step-by-step implementation guide](#step-by-step-implementation-guide)
9. [Testing](#testing)
10. [Using it at your company](#using-it-at-your-company)
11. [Out of scope](#out-of-scope)

---

## How it works

Two review flows share the same code base:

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

The model receives tools and decides itself what to fetch. The loop is
hardened against model errors (JSON retries, repeated-tool-call detection,
tool-error aborts, structured run logging).

Tools available to the model in the agentic flow:

| Tool | Returns |
|------|---------|
| `get_git_diff` | Branch diff vs. base branch (three-dot + uncommitted changes) and changed files |
| `get_file` | Current content of a file (path-safe, sensitive-file-safe) |
| `search_code` | Case-insensitive substring search, capped at `search_max_hits` |
| `get_file_at` | Content of a file at an older git revision (e.g. `master`) |
| `get_method` | A single method body from a Java file |
| `get_tests` | Test files/methods that reference a production class |
| `get_callers` | Call sites of a method, scoped by its class |
| `get_callees` | Methods called by a given method |
| `get_commit_log` | Commits of the branch ahead of the base, with messages |
| `get_file_diff` | Diff restricted to one file |

**Review process (company chain of thought)** — both flows work through five
silent stages before returning the final JSON:

1. **SCOPE** — identify the changed files and concrete changed code regions.
2. **FIND** — look for the defect classes (functional errors, null handling,
   missing validation, security, error handling, edge cases, concurrency,
   missing tests).
3. **VERIFY** — confirm each candidate against the actual code (using tools in
   the agentic flow) and drop anything without evidence.
4. **FILTER** — remove pure style/formatting, findings outside the changed
   files, duplicates, and non-actionable speculation.
5. **FORMAT** — output **only** the AC13 JSON
   `{"findings":[{severity,file,line,title,description,recommendation}]}`.

---

## Prerequisites

| Tool | Version | Purpose |
|------|---------|---------|
| Java (JDK, with `javac`) | 17 or 21 | Build and run |
| Gradle | 9.5 (wrapper included) | Build |
| Git | any recent | Repository access |
| Ollama **or** DeepSeek | any recent | Model backend (profiles `local` / `deepseek`) |

> The jar contains Java 17 bytecode, so it runs on both Java 17 and Java 21.
> Both have been verified: JDK 17 (Temurin) and JDK 21 (Temurin 21.0.12 LTS)
> build the project and run the review flows. To build you need a **full JDK**
> (with `javac`). On this machine `/usr/lib/jvm/java-17-openjdk-amd64` is
> JRE-only — use:
>
> ```bash
> export JAVA_HOME=/home/vincent/.jdks/jbr-17.0.12   # JDK 17
> # or: export JAVA_HOME=/tmp/jdk-21.0.12.1+1       # JDK 21 (Temurin)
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
`results/review-<timestamp>.json` (agentic mode); every run also writes a
structured NDJSON log to `results/logs/`.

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

## Command line & input parameters

The program has two flows, selected by the first argument, plus options and a
positional repository path.

### Usage

```bash
# Complete chunked review process (default flow)
java -jar build/libs/review-agent.jar [--profile NAME] [--mode java|webtests] <repo>

# Agentic diff review
java -jar build/libs/review-agent.jar agentic [--profile NAME] <repo>
```

### CLI arguments

| Argument | Required | Meaning |
|----------|----------|---------|
| `agentic` | no | Must be the **first** argument. Runs the agentic diff review (US-001) instead of the complete chunked process. |
| `--profile NAME` | no | Selects the profile from `review-agent.toml` (e.g. `local`, `company`, `deepseek`). CLI wins over the `REVIEW_PROFILE` environment variable. Default: `local`. |
| `--mode java\|webtests` | no | Chunked flow only. `java` = review all `*.java` files; `webtests` = review all `*WebTest.java` files. Default: `java`. |
| `<repo>` | yes | Path to the local Git repository to review (positional). Must be a directory and a Git repository. |

### Environment variables

| Variable | Purpose |
|----------|---------|
| `REVIEW_PROFILE` | Default profile when `--profile` is not given (`local` if unset). |
| `DEEPSEEK_API_KEY` | API key for the `deepseek` profile (read only from the environment or a gitignored `.env`). |
| `COMPANY_OLLAMA_API_KEY` | API key for the `company` profile. |

The program also reads a local gitignored `.env` file from the working
directory; real OS environment variables always win.

### Exit codes

| Code | Meaning |
|------|---------|
| `0` | Review completed successfully |
| `1` | Review failed or is incomplete (model errors, chunk errors, iteration limit) |
| `2` | Usage, configuration or repository error (bad arguments, missing config, unknown profile, missing API key, path is not a Git repository) |

### Examples

```bash
# Chunked review of all Java files with the local Ollama model
java -jar build/libs/review-agent.jar /path/to/repo

# Chunked review of all *WebTest.java files
java -jar build/libs/review-agent.jar --mode webtests /path/to/repo

# Agentic diff review of the current feature branch (three-dot diff vs base)
java -jar build/libs/review-agent.jar agentic /path/to/repo

# Use the DeepSeek model (faster than the local Ollama model)
export DEEPSEEK_API_KEY=sk-...          # or put it in the gitignored .env
java -jar build/libs/review-agent.jar --profile deepseek agentic /path/to/repo

# Use the company-internal OpenAI-compatible endpoint
java -jar build/libs/review-agent.jar --profile company --mode java /path/to/repo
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
base_branch = "master"

# Local Ollama (native /api/chat)
[[profiles]]
name = "local"
kind = "ollama"
base_url = "http://localhost:11434"
model = "qwen3:1.7b-q4_K_M"

# Company-internal endpoint (OpenAI-compatible /v1/chat/completions)
[[profiles]]
name = "company"
kind = "openai"
base_url = "https://ollama.company.internal"
model = "company-review-model"
api_key_env = "COMPANY_OLLAMA_API_KEY"

# DeepSeek (OpenAI-compatible /v1/chat/completions)
[[profiles]]
name = "deepseek"
kind = "openai"
base_url = "https://api.deepseek.com"
model = "deepseek-chat"
api_key_env = "DEEPSEEK_API_KEY"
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
| `base_branch` | `master` | Base branch for the feature-branch diff (US-005) |
| `[[profiles]]` | `local` (default) | Profiles `local`/`company`/`deepseek` — `name`, `kind` (`ollama`/`openai`), `base_url`, `model`, `api_key_env` |

### Recommended settings for small local models

Small models (e.g. 1.7B–8B) need lower temperature for reliable JSON, smaller
chunks, and tighter loop limits. Recommended `review-agent.toml` for a small
Ollama model:

```toml
# Small-model tuning
max_agent_iterations = 6
max_json_retries = 3
max_repeated_tool_calls = 2
max_consecutive_tool_errors = 2
search_max_hits = 10
review_context_budget_tokens = 4000
review_temperature = 0.2

[[profiles]]
name = "local"
kind = "ollama"
base_url = "http://localhost:11434"
model = "qwen3:1.7b-q4_K_M"   # or qwen2.5-coder:1.5b / qwen3:8b
```

| Parameter | Default | Small model | Why |
|-----------|---------|-------------|-----|
| `review_temperature` | `0.8` | `0.2` | Chunked flow only (the agentic flow is fixed at `0.0`). Lower temperature makes small models produce valid JSON far more reliably. |
| `review_context_budget_tokens` | `8000` | `4000` | Small context windows: smaller chunks reduce "lost in the middle" errors and out-of-window failures. |
| `max_agent_iterations` | `10` | `6` | Small models wander more; stop earlier instead of spending time on loops. |
| `max_json_retries` | `2` | `3` | Give a small model more chances to repair malformed JSON. |
| `max_repeated_tool_calls` | `3` | `2` | Small models repeat identical tool calls more often — abort sooner. |
| `max_consecutive_tool_errors` | `3` | `2` | Fail fast on tool misuse instead of burning iterations. |
| `search_max_hits` | `20` | `10` | Less search context per call keeps the context window free. |

> For larger cloud models (e.g. DeepSeek) the defaults are fine; only
> `review_temperature = 0.2`–`0.4` is also worth setting if you see malformed
> JSON in the chunked flow.

### Which mode should I use — agentic or chunked?

| Situation | Recommended mode |
|-----------|------------------|
| Small local model (≤ 8B, e.g. `qwen3:1.7b`, `qwen2.5-coder:1.5b`) | **Chunked** (the default, no `agentic`) |
| Larger/cloud model with good tool use (DeepSeek, `qwen3:8b`+) | **Agentic** for diff-focused reviews; chunked for full-file reviews |
| You specifically want a diff-only review where the model explores on its own | **Agentic** — the model must support tools |

Reasons to prefer the **chunked** flow with small models:

- Fresh context per chunk, no tool definitions, one simple task per call —
  far fewer ways to fail.
- Small models use tools unreliably (wrong names, invented arguments,
  repeated calls, long loops). The agentic loop's safety limits catch these,
  but the review often ends incomplete or very slow.
- The agentic context grows with every tool result; a long loop can overflow
  a small context window. Chunked keeps each context strictly bounded.

Reasons to prefer the **agentic** flow:

- The model is strong enough to use tools sensibly (DeepSeek-class models).
- You want the review focused on the **branch diff** and the model should
  decide itself which files, methods or tests to inspect.

Check whether an Ollama model supports tools before using agentic mode:

```bash
curl http://localhost:11434/api/tags
# look for "capabilities": [..., "tools", ...]
```

### Secrets

- API keys are read **only** from the environment, via the variable named in
  `api_key_env` (e.g. `DEEPSEEK_API_KEY`).
- A local, git-ignored `.env` file is loaded additionally; real OS environment
  variables win.

```bash
# .env (git-ignored — never commit this file)
DEEPSEEK_API_KEY=sk-...
COMPANY_OLLAMA_API_KEY=sk-...
```

- `.env`, `*.pem`, `*.key`, `*.p12` are git-ignored; no API key lives in the
  repository.
- Profile selection: `--profile <name>` (CLI) or `REVIEW_PROFILE` (env);
  default is `local`.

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

**Run log (US-008)** — every run additionally writes a new, unique structured
NDJSON log to `results/logs/run-<yyyyMMdd-HHmmss>[-<n>].ndjson`. One JSON
object per line with the fields `timestamp`, `run_id`, `flow`, `event`,
`phase`, `iteration`/`chunk` and a redacted `payload`.

Event types: `run_start` (includes the resolved, non-secret config snapshot),
`context_reset`, `llm_request`, `model_response`, `tool_call`, `tool_result`,
`tool_rejection`, `json_retry`, `final_answer`, `run_end`.

```bash
# Inspect the events of the latest run
jq -r '[.timestamp,.event,.phase,((.iteration // .chunk) // "-")] | @tsv' \
    $(ls -t results/logs/*.ndjson | head -1)
```

---

## Project structure

```
src/main/java/org/vf/
├── Main.java                     # CLI entry (complete process + agentic)
├── agent/AgentLoop.java          # hardened agentic loop (US-001/US-006)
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
│   └── OpenAiCompatibleClient.java # /v1/chat/completions (kind = openai, incl. DeepSeek)
├── tools/
│   ├── Tool.java, ToolRegistry.java
│   ├── GitDiffTool.java          # get_git_diff (feature-branch diff, US-005)
│   ├── GetFileTool.java          # get_file (path-safe, sensitive-file-safe)
│   ├── SearchCodeTool.java       # search_code (case-insensitive substring)
│   ├── GetFileAtTool.java        # get_file_at (old file version, revision-validated)
│   ├── GetMethodTool.java        # get_method (single method)
│   ├── GetTestsTool.java         # get_tests (test discovery)
│   ├── GetCallersTool.java       # get_callers (class-scoped call sites)
│   ├── GetCalleesTool.java       # get_callees (called methods)
│   ├── GetCommitLogTool.java     # get_commit_log (branch commits)
│   ├── GetFileDiffTool.java      # get_file_diff (per-file diff)
│   ├── SensitiveFileFilter.java  # blocks .env, *.pem, *.key, *.p12, ...
│   ├── GitRunner/GitRevisions/ToolPaths/JavaSource.java  # shared helpers (US-009)
│   └── Tools.java                # output size caps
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
    ├── SecretRedactor.java       # masks sk-… keys / Bearer tokens
    └── RunLog.java               # structured NDJSON run log (US-008)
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
  `kind = "openai"` (company endpoint and DeepSeek).

### Step 4 — Tools and security

- `Tool` interface: `name()`, `description()`, `parametersSchema()`, `execute()`.
- `ToolRegistry` — the loop only knows the registry, never individual tools.
- `GetFileTool`/US-009 file tools — repo-relative only; reject absolute paths,
  `..` traversal, symlink escapes, directories, and sensitive files.
- Git revisions supplied by the model are validated with
  `git rev-parse --verify --end-of-options <rev>^{commit}` before use, so a
  revision can never be interpreted as a Git option.
- `SecretRedactor` — masks `sk-…` keys and Bearer tokens before anything is
  logged or sent to the model.
- `AgentLoop` logs `[SECURITY] …` whenever the model calls an unknown tool or a
  tool call is rejected; rejected calls get feedback with the list of allowed
  tools (US-006).

### Step 5 — Review parser

`ReviewParser.parse(output)` extracts JSON from markdown fences or raw text,
repairs trailing commas, validates every field against the Java model, accepts
`line` as a numeric string, and never trusts the model blindly.

### Step 6 — Agent loop (US-001)

Single loop with hardening: system prompt + tools → LLM → execute tool calls →
feed results back → repeat until final JSON or limits. Includes JSON correction
retries, repeated-tool-call detection, consecutive tool-error aborts, transient
IO retries, and structured run-log events (US-008).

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

132 JUnit 5 tests, `0` failures. Coverage highlights:

| Area | Tests |
|------|-------|
| `ConfigLoader` | profile loading (incl. `deepseek`), defaults, CLI/env selection, missing key, unknown profile, invalid kind, literal `api_key` ignored |
| `EnvLoader` | `.env` parsing, OS wins, quotes, comments |
| `OllamaClient` / `OpenAiCompatibleClient` | mock HTTP server: request format, tool calls, auth header, error statuses |
| `AgentLoop` | tool execution, JSON retries, repeated-call abort, tool-error abort, IO retry, rejection feedback, run-log events |
| `GetFileTool` / `SearchCodeTool` | traversal, symlink, sensitive files, max hits, binary skip |
| `GitDiffTool` / `GitDiffToolFeatureBranchTest` | feature-branch three-dot diff, working-tree inclusion, fallback, metadata, error cases |
| US-009 tools | `get_file_at` revision validation/option injection, `get_method` extraction, `get_tests`, `get_callers`/`get_callees`, `get_commit_log`, `get_file_diff` |
| `ReviewParser` | fences, multiple objects, trailing commas, severity validation, `line` as string |
| `Chunker` / `Aggregator` / `Merger` / pipeline | budget, oversized skip, dedup/sort, empty mode |
| `RunLog` | NDJSON events, common fields, redaction, new file per run |
| `GoldStandardTest` | US-007 gold standard parses and matches the KI-Review test repository |

Run them:

```bash
./gradlew test
```

> End-to-end reviews with the local dummy model are slow and unreliable — for
> verification it is enough to check that the model endpoint is reachable, or
> run a real review with the `deepseek` profile.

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

For a company-internal OpenAI-compatible `/v1/chat/completions` endpoint:

```toml
[[profiles]]
name = "company"
kind = "openai"
base_url = "https://ollama.company.internal"
model = "company-review-model"
api_key_env = "COMPANY_OLLAMA_API_KEY"
```

### 3. DeepSeek profile (fast cloud model)

DeepSeek uses the OpenAI-compatible client:

```toml
[[profiles]]
name = "deepseek"
kind = "openai"
base_url = "https://api.deepseek.com"
model = "deepseek-chat"
api_key_env = "DEEPSEEK_API_KEY"
```

Set the key only in the environment or in the gitignored `.env`:

```bash
export DEEPSEEK_API_KEY=sk-...
# or: echo "DEEPSEEK_API_KEY=sk-..." >> .env   (never commit)
```

Run:

```bash
java -jar build/libs/review-agent.jar --profile deepseek agentic /path/to/repo
```

### 4. Data protection

- All code stays on the machines you point the agent at; the agent only talks
  to the configured `base_url`.
- API keys never appear in `review-agent.toml`, logs, tool results, or the
  repository.
- Sensitive files (`.env`, `*.pem`, `*.key`, `*.p12`, the agent's own config)
  are blocked from all file-reading tools — including historical revisions;
  secret-looking values are redacted before they reach the model.
- Unknown tools and rejected tool calls are logged as `[SECURITY]` events and
  also recorded in the NDJSON run log.

---

## Out of scope

- GitHub/GitLab integration, automatic PR comments
- Vector database / embeddings / RAG
- Full AST-based analysis or a call-graph database (US-009 uses line-based heuristics)
- Multi-agent systems, MCP, LangGraph/Spring AI
- Secret managers (Vault etc.) — environment variables suffice for V0
- Fine-tuning, persistent agent memory, Web UI, automatic code changes
