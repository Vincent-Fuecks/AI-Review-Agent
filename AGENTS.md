# KI-Review-Agent — Agent Guidelines

## Project

Agentic code review prototype (V0) that lets an LLM review a local Git repository by
calling tools instead of receiving the whole repository as prompt context.

- User Story: `US/US-001.txt`
- Language: Java 17 (no Spring Boot)
- Build: Gradle 9.5 wrapper (`build.gradle.kts`)
- Dependencies: Jackson 2.18.3 (JSON), JDK `java.net.http.HttpClient` (HTTP), Git CLI
- Entry point: `org.vf.Main`
- Runnable artifact: `build/libs/review-agent.jar` (self-contained fat jar)

## Commands

Build system: `./gradlew` — always run with Java 17, because the system default Java is 1.6:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64

./gradlew test        # compile + run all tests
./gradlew jar         # build build/libs/review-agent.jar
./gradlew test jar    # both
```

Run a review:

```bash
# Complete review process (US-002 + US-003), default mode java
java -jar build/libs/review-agent.jar [--profile local|company] [--mode java|webtests] <repo>

# Agentic diff review (US-001)
java -jar build/libs/review-agent.jar agentic [--profile local|company] <repo>
```

Configuration (US-003) comes exclusively from `review-agent.toml`; API keys are
never in the file — they are read from the environment variable referenced by
`api_key_env`. A local gitignored `.env` is loaded additionally (OS env wins).

| Setting | Default | Description |
|---------|---------|-------------|
| `max_agent_iterations` | `10` | Agent loop limit |
| `max_json_retries` | `2` | JSON correction retries |
| `max_repeated_tool_calls` | `3` | Identical tool calls before abort |
| `max_consecutive_tool_errors` | `3` | Failed tool calls in a row before abort |
| `search_max_hits` | `20` | Max search_code results |
| `review_context_budget_tokens` | `8000` | Token budget per chunk |
| `review_temperature` | `0.8` | Chunk review temperature |
| `results_dir` | `results` | Result directory |
| `[[profiles]]` | `local` (default) | `name`, `kind` (`ollama`/`openai`), `base_url`, `model`, `api_key_env` |

`REVIEW_PROFILE` env or `--profile` selects a profile (CLI wins).

## Architecture

Package `org.vf`:

- **`Main`** — CLI entry. Validates the repository path (exists + is a Git repo),
  loads `Config`, selects the LLM client, registers tools, runs the loop, writes
  the result to `results/review-<timestamp>.json`, prints findings summary.
  Exit codes: `0` success, `1` review failed/incomplete, `2` usage/config/repo errors.
- **`agent/AgentLoop`** — the agentic loop: system prompt + tool definitions,
  call LLM, execute returned tool calls, feed results back as `tool` messages,
  repeat until final answer or `MAX_AGENT_ITERATIONS`. Tool results become part
  of the context (AC16). Iteration limit marks the review incomplete (AC11).
- **`llm/`** — `LlmClient` interface; `ChatMessage`, `ChatResponse`, `ToolCall`
  records; `OllamaClient` (native `/api/chat`, kind `ollama`) and
  `OpenAiCompatibleClient` (`/v1/chat/completions`, kind `openai`, optional
  Bearer key). Tool results carry `tool_name` (Ollama) and `tool_call_id` (OpenAI).
- **`tools/`** — `Tool` interface + `ToolRegistry`. Tools are never wired into the
  loop directly; new tools are added by registration only.
  - `GitDiffTool` — `git diff HEAD~1 HEAD` + changed file list (AC03/AC04).
  - `GetFileTool` — file content by repo-relative path. Rejects absolute paths,
    `..` traversal, symlink escapes; missing files return a clean error (AC07).
  - `SearchCodeTool` — case-insensitive substring search over text files, skips
    `.git`/build dirs/binary files, capped at `SEARCH_MAX_HITS` (AC08).
- **`prompt/Prompt`** — English system prompt with tool usage and the JSON
  output contract (AC12/AC15).
- **`parser/ReviewParser`** — extracts the JSON object from the model output and
  validates it against the Java model; never trusts the model blindly (AC13/AC14).
- **`model/`** — `Finding`, `ReviewResult`, `Severity` (`HIGH`/`MEDIUM`/`LOW`).
- **`config/Config`** — env-based configuration with validation.
- **`util/Log`** — console logging with `[INFO]`/`[AGENT]`/`[ERROR]` prefixes.
  Never log secrets or credentials (AC17).

Data flow: repo path → validation → config → LLM client → AgentLoop
(system prompt + tools) → model tool calls → tool results returned to model →
final JSON → `ReviewParser` validation → `results/review-<timestamp>.json`.

### US-002 — context-minimal chunked review

`Main` also provides the phase commands `aggregate` / `review` / `merge` / `run`
with `--mode java|webtests` (see `US/002.md`). Every phase starts with a fresh
context; the review model gets no tools and no skills — the whole task is part
of the initial prompt.

- **`chunked/Mode`** — JAVA (`*.java`) or WEBTESTS (`*WebTest.java`).
- **`chunked/Aggregator`** — collects matching files in discovery order.
- **`chunked/TokenEstimator`** — token estimate: `ceil(chars / 4)`.
- **`chunked/Chunker`** — bundles files into chunks that fit
  `REVIEW_CONTEXT_BUDGET_TOKENS` (default 8000). Files are never split; files
  that don't fit even into an empty chunk are skipped and reported as HIGH
  findings in the merged result.
- **`chunked/ChunkedPrompt`** — system prompt + `docs/JAVA.md` / `docs/WEBTESTS.md`
  + chunk files. No AGENTS.md, no tool definitions.
- **`chunked/ChunkReviewRunner`** — one single LLM call per chunk.
- **`chunked/Merger`** — exact dedup (file+line+title), severity sort, skipped
  files as HIGH findings, `chunk_errors` collection.
- **`chunked/ChunkedReviewPipeline`** — disk-based phase orchestration:
  `results/<mode>/aggregation.json`, `chunks/plan.json`, `chunks/chunk-NNN.json`,
  `merged.json`.

## Conventions

- **Java 17 only.** No Spring Boot, no extra HTTP/JSON libraries beyond Jackson.
- **English everywhere** — code, comments, prompts, and JSON output.
- **Tool Registry** — add tools via `ToolRegistry.register(...)`, never via
  `if (toolName.equals(...))` in the loop.
- **Path safety** — `GetFileTool` must keep rejecting absolute paths, `..`
  traversal, and symlink escapes; do not weaken the `startsWith(repoRoot)` checks.
- **Structured output** — final review is always the AC13 JSON shape:
  `{"findings":[{"severity","file","line","title","description","recommendation"}]}`;
  `line` is optional; empty result is `{"findings":[]}`.
- **Errors** — understandable messages and non-zero exit codes; invalid model
  JSON is a clean error, not a crash (AC14).
- **No full-repo prompt** — the initial LLM call contains only system prompt +
  tool definitions; context is built through tool calls (AC15).

## Testing

- JUnit 5 (BOM 6.0.0); tests under `src/test/java` mirror `src/main/java`.
- Client tests use `com.sun.net.httpserver.HttpServer` as a mock backend and
  assert request format + response parsing (Ollama and DeepSeek).
- `AgentLoopTest` uses a scripted `LlmClient` to verify tool execution, final
  answer parsing, invalid JSON handling, unknown tools, the iteration limit,
  JSON correction retries, repeated-tool-call detection, consecutive tool-error
  aborts, and transient IO retries.
- `GitDiffToolTest` creates a real temporary git repository.
- Run `./gradlew test` before finalizing any change (currently 90 tests).
- End-to-end agentic flow: use `LLM_PROVIDER=deepseek` — the local dummy model
  `qwen3:1.7b-q4_K_M` does not emit tool calls and is only suitable for
  plumbing checks.

## Agent-loop resilience

The agentic loop (US-001) is hardened against model errors:

- invalid final JSON is sent back to the model for correction
  (`MAX_JSON_RETRIES`, default 2),
- repeated identical tool calls abort the loop (`MAX_REPEATED_TOOL_CALLS`, default 3),
- consecutive failed tool calls abort the loop
  (`MAX_CONSECUTIVE_TOOL_ERRORS`, default 3),
- transient LLM request errors are retried once,
- `ReviewParser` extracts JSON from fences/multiple objects, repairs trailing
  commas, and accepts `line` as a numeric string.

## Notes

- `reasonix.toml` (schema v3) configures the coding agent: DeepSeek + Ollama
  providers, sandbox `workspace_root` pinned to this project, and the skill
  root `agent/skills`.
- Agent Skills:
  - `001_US_check` — pre-implementation US review (`.agents/skills/001_US_check/SKILL.md`)
  - `review-java` — US-002 pipeline, JAVA mode (`.agents/skills/review-java/SKILL.md`)
  - `review-java-webtests` — US-002 pipeline, WEBTESTS mode (`.agents/skills/review-java-webtests/SKILL.md`)
- US-002 review knowledge lives in `docs/JAVA.md` and `docs/WEBTESTS.md`; these
  files are injected into every chunk prompt and must stay English.
- `results/` is git-ignored; result files are generated artifacts. US-002
  writes `results/java/` and `results/webtests/`.
- The review target repository for tests is `/home/vincent/Desktop/Repository/KI-Review`.
