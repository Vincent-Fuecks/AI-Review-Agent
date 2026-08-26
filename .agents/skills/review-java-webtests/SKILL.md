---
name: review-java-webtests
description: Context-minimal review of all *WebTest.java files in a repository. Aggregates the webtest files, reviews them in budgeted chunks with a fresh LLM context per chunk, and merges the results. Use when the user asks for a webtest review or invokes /review-java-webtests.
---

# review-java-webtests

Runs the context-minimal webtest review pipeline (US-002) for all `*WebTest.java`
files of a local repository, using the model profile from `review-agent.toml` (US-003).

## Principles

- The complete process runs in one command; internally every phase starts with a
  fresh context.
- The model has no skills and no tools; the complete task is part of the initial
  prompt of each chunk.
- Each chunk prompt contains: system prompt + `docs/WEBTESTS.md` + the chunk files.
  It does NOT contain AGENTS.md or skill instructions.
- API keys are never passed to the model and never stored in the repository.
- Never modify the repository under review.

## Inputs

- Repository path (ask the user when it is not provided).
- `docs/WEBTESTS.md` — review-specific webtest knowledge (read automatically by the CLI).
- `review-agent.toml` — connection profiles (`local`, `company`) and settings.
- API keys come from the environment referenced by `api_key_env`.

## Steps

1. Build the agent (Java 17 required):

   ```bash
   export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
   ./gradlew test jar
   ```

2. Run the complete review process (aggregate → chunked review → merge):

   ```bash
   java -jar build/libs/review-agent.jar --mode webtests [--profile local|company] <repository>
   ```

3. Report `results/webtests/merged.json` to the user, including the number of
   findings and any `chunk_errors` or `files_skipped`.

## Result files

- `results/webtests/aggregation.json` — collected files
- `results/webtests/chunks/plan.json` — chunk plan
- `results/webtests/chunks/chunk-NNN.json` — per-chunk results
- `results/webtests/merged.json` — final merged result
