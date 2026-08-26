---
name: review-java-webtests
description: Context-minimal review of all *WebTest.java files in a repository. Aggregates the webtest files, reviews them in budgeted chunks with a fresh LLM context per chunk, and merges the results. Use when the user asks for a webtest review or invokes /review-java-webtests.
---

# review-java-webtests

Runs the context-minimal webtest review pipeline (US-002) for all `*WebTest.java`
files of a local repository.

## Principles

- Every phase starts with a fresh context.
- The Ollama model has no skills and no tools; the complete task is part of the
  initial prompt of each chunk.
- Each chunk prompt contains: system prompt + `docs/WEBTESTS.md` + the chunk files.
  It does NOT contain AGENTS.md or skill instructions.
- Never modify the repository under review.

## Inputs

- Repository path (ask the user when it is not provided).
- `docs/WEBTESTS.md` — review-specific webtest knowledge (read automatically by the CLI).
- Model configuration from the environment (`OLLAMA_URL`, `OLLAMA_MODEL`).

## Steps

1. Build the agent (Java 17 required):

   ```bash
   export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
   ./gradlew test jar
   ```

2. Phase 1 — aggregate all `*WebTest.java` files:

   ```bash
   java -jar build/libs/review-agent.jar aggregate --mode webtests <repository>
   ```

3. Phase 2 — review the files in budgeted chunks (fresh context per chunk):

   ```bash
   java -jar build/libs/review-agent.jar review --mode webtests <repository>
   ```

4. Phase 3 — merge the chunk results:

   ```bash
   java -jar build/libs/review-agent.jar merge --mode webtests <repository>
   ```

5. Report `results/webtests/merged.json` to the user, including the number of
   findings and any `chunk_errors` or `files_skipped`.

## Shortcut

All three phases at once:

```bash
java -jar build/libs/review-agent.jar run --mode webtests <repository>
```

## Result files

- `results/webtests/aggregation.json` — collected files (phase 1)
- `results/webtests/chunks/plan.json` — chunk plan
- `results/webtests/chunks/chunk-NNN.json` — per-chunk results (phase 2)
- `results/webtests/merged.json` — final merged result (phase 3)
