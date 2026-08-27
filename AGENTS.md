# KI-Review-Agent — Agent Guidelines

## Project

Agentic code review prototype that lets an LLM review a local Git repository by
calling tools instead of receiving the whole repository as prompt context.

- User Stories: `US/US-001.txt` (agentic diff review), `US/002.md` (context-minimal
  chunked review), `US/003.md` (profiles, secrets, file-access security),
  `US/005.md` (feature-branch diff), `US/006.md` (tool-call feedback),
  `US/007.md` (dummy-project branch-vs-master test), `US/008.md` (structured
  NDJSON model-interaction logging), `US/009.md` (additional review tools:
  get_file_at, get_method, get_tests, get_callers/get_callees, get_commit_log,
  get_file_diff)
- Language: Java 17 bytecode (builds with JDK 17 or 21, no Spring Boot)
- Build: Gradle 9.5 wrapper (`build.gradle.kts`)
- Dependencies: Jackson 2.18.3 (JSON), tomlj 1.1.1 (TOML config), JDK
  `java.net.http.HttpClient` (HTTP), Git CLI
- Entry point: `org.vf.Main`
- Runnable artifact: `build/libs/review-agent.jar` (self-contained fat jar)

## Commands

Build system: `./gradlew` — run it with a full JDK (17 or 21). The system default
Java is 1.6 and `/usr/lib/jvm/java-17-openjdk-amd64` is JRE-only, so use e.g.:

```bash
export JAVA_HOME=/home/vincent/.jdks/jbr-17.0.12   # full JDK 17 with javac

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
| `base_branch` | `master` | Base branch for the feature-branch diff |
| `[[profiles]]` | `local` (default) | Profiles: `local` (ollama), `company` (openai), `deepseek` (openai) — `name`, `kind` (`ollama`/`openai`), `base_url`, `model`, `api_key_env` |

`REVIEW_PROFILE` env or `--profile` selects a profile (CLI wins).

## Architecture

Package `org.vf`:

- **`Main`** — CLI entry. Two flows: the complete chunked review
  (`[--profile] [--mode java|webtests] <repo>`) and the agentic diff review
  (`agentic [--profile] <repo>`). Loads `Config`, selects the LLM client,
  registers tools, runs the flow, writes results. Exit codes: `0` success,
  `1` review failed/incomplete, `2` usage/config/repo errors.
- **`agent/AgentLoop`** — the agentic loop: system prompt + tool definitions,
  call LLM, execute returned tool calls, feed results back as `tool` messages,
  repeat until final answer or `max_agent_iterations`. Hardened: JSON correction
  retries, repeated-tool-call detection, consecutive tool-error abort, IO retry,
  `[SECURITY]` logging for rejected/unknown tool calls, secret redaction in
  tool results. Rejected tool calls (unknown tool, invalid/nameless call) get
  feedback with the full list of allowed tools from the registry (US-006).
- **`llm/`** — `LlmClient` interface; `ChatMessage`, `ChatResponse`, `ToolCall`
  records; `OllamaClient` (native `/api/chat`, kind `ollama`) and
  `OpenAiCompatibleClient` (`/v1/chat/completions`, kind `openai`, optional
  Bearer key). Tool results carry `tool_name` (Ollama) and `tool_call_id` (OpenAI).
- **`tools/`** — `Tool` interface + `ToolRegistry`. Tools are never wired into the
  loop directly; new tools are added by registration only.
  - `GitDiffTool` — on a feature branch: `git diff <base>...<branch>` plus
    uncommitted working-tree changes (`git diff HEAD`, staged + unstaged);
    on the base branch / detached HEAD: fallback `git diff HEAD~1 HEAD`.
    Result includes `changed_files`, `diff`, `branch`, `base_branch` (US-005).
  - `GetFileTool` — file content by repo-relative path. Rejects absolute paths,
    `..` traversal, symlink escapes, and sensitive files (AC07/US-003).
  - `SearchCodeTool` — case-insensitive substring search over text files, skips
    `.git`/build dirs/binary files/sensitive files, capped at `search_max_hits`.
  - US-009 tools — `GetFileAtTool` (old file versions, revision-validated),
    `GetMethodTool`/`GetCalleesTool` (string/comment-aware method extraction),
    `GetTestsTool` (test discovery), `GetCallersTool` (class-scoped call sites),
    `GetCommitLogTool` (branch commits), `GetFileDiffTool` (per-file diff).
  - `SensitiveFileFilter` — blocks `.env`, `*.pem`, `*.key`, `*.p12`,
    `review-agent.toml` etc.
- **`prompt/Prompt`** — English system prompt with tool usage, the "only the
  listed tools are allowed" note (US-006), the chain-of-thought review stages
  (SCOPE → FIND → VERIFY → FILTER → FORMAT) and the JSON output contract (AC12/AC15).
- **`parser/ReviewParser`** — extracts the JSON object from the model output and
  validates it against the Java model; never trusts the model blindly (AC13/AC14).
  Repairs trailing commas, accepts `line` as numeric string, finds JSON in
  fences/multiple objects.
- **`model/`** — `Finding`, `ReviewResult`, `Severity` (`HIGH`/`MEDIUM`/`LOW`).
- **`config/`** — `Config` (resolved settings), `ConfigLoader` (reads
  `review-agent.toml`), `EnvLoader` (OS env + gitignored `.env`), `Profile`.
  API keys only via `api_key_env` — never from the file.
- **`util/`** — `Log` (`[INFO]`/`[AGENT]`/`[WARN]`/`[ERROR]`, no secrets),
  `SecretRedactor` (masks `sk-…` keys and Bearer tokens), and `RunLog`
  (structured NDJSON run log with `context_reset`, model/tool events and the
  saved config snapshot, US-008).

Data flow: repo path → validation → config → LLM client → AgentLoop
(system prompt + tools) → model tool calls → tool results returned to model →
final JSON → `ReviewParser` validation → `results/review-<timestamp>.json`.

### US-002 — context-minimal chunked review

The default CLI flow (`[--profile] [--mode java|webtests] <repo>`) runs the
complete process: aggregate → budgeted chunk review → merge (see `US/002.md`).
Every phase starts with a fresh context; the review model gets no tools and no
skills — the whole task is part of the initial prompt.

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

- **Java 17 bytecode** — build with JDK 17 or 21 (`--release 17`). No Spring
  Boot, no extra HTTP/JSON libraries beyond Jackson/tomlj.
- **English everywhere** — code, comments, prompts, and JSON output.
- **Tool Registry** — add tools via `ToolRegistry.register(...)`, never via
  `if (toolName.equals(...))` in the loop.
- **Path safety** — `GetFileTool` must keep rejecting absolute paths, `..`
  traversal, and symlink escapes; do not weaken the `startsWith(repoRoot)` checks.
- **Secret safety** — API keys only via `api_key_env` (never in `review-agent.toml`,
  never logged, never sent to the model). Sensitive files stay blocked; tool
  results are redacted before reaching the model.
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
  assert request format + response parsing (Ollama and OpenAI-compatible clients).
- `AgentLoopTest` uses a scripted `LlmClient` to verify tool execution, final
  answer parsing, invalid JSON handling, unknown tools, the iteration limit,
  JSON correction retries, repeated-tool-call detection, consecutive tool-error
  aborts, and transient IO retries.
- `GitDiffToolTest` creates a real temporary git repository.
- `GitDiffToolFeatureBranchTest` (US-007) compares a dummy feature branch A
  against master in a real temporary repository — fully offline, no LLM.
- `GoldStandardTest` verifies `US/007-gold-standard.md`: it must parse with
  `ReviewParser` and be consistent with the committed code on `test-branch` of
  the KI-Review repository (skipped when that repository is unavailable).
- Run `./gradlew test` before finalizing any change (currently 132 tests).
- Do not run end-to-end reviews with the local dummy model in tests — it is slow
  and unreliable. Checking that Ollama is reachable (`/api/tags`) is enough.

## Agent-loop resilience

The agentic loop (US-001) is hardened against model errors:

- invalid final JSON is sent back to the model for correction
  (`max_json_retries`, default 2),
- repeated identical tool calls abort the loop (`max_repeated_tool_calls`, default 3),
- consecutive failed tool calls abort the loop
  (`max_consecutive_tool_errors`, default 3),
- transient LLM request errors are retried once,
- `ReviewParser` extracts JSON from fences/multiple objects, repairs trailing
  commas, and accepts `line` as a numeric string.

## Notes

- `reasonix.toml` (schema v3) configures the coding agent: DeepSeek + Ollama
  providers, sandbox `workspace_root` pinned to this project, and the skill
  root `agent/skills`.
- `review-agent.toml` is the single source of configuration for the review
  agent itself (US-003). Never put API keys there; use `api_key_env` and a
  gitignored `.env` (OS env wins).
- DeepSeek review profile: `--profile deepseek` uses the OpenAI-compatible
  client against `https://api.deepseek.com` (`deepseek-chat`); the API key is
  read from `DEEPSEEK_API_KEY` (OS env or gitignored `.env`).
- Agent Skills:
  - `001_US_check` — pre-implementation US review (`.agents/skills/001_US_check/SKILL.md`)
  - `review-java` — US-002 pipeline, JAVA mode (`.agents/skills/review-java/SKILL.md`)
  - `review-java-webtests` — US-002 pipeline, WEBTESTS mode (`.agents/skills/review-java-webtests/SKILL.md`)
- US-002 review knowledge lives in `docs/JAVA.md` and `docs/WEBTESTS.md`; these
  files are injected into every chunk prompt and must stay English.
- `results/`, `.env`, `*.pem`, `*.key`, `*.p12` are git-ignored. Result files
  are generated artifacts; US-002 writes `results/java/` and `results/webtests/`.
- The review target repository for tests is `/home/vincent/Desktop/Repository/KI-Review`.
