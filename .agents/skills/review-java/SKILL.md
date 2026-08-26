---
name: review-java
description: Context-minimal review of all Java files in a repository. Aggregates all *.java files, reviews them in budgeted chunks with a fresh LLM context per chunk, and merges the results. Use when the user asks for a Java review or invokes /review-java.
---

# review-java

Runs the context-minimal Java review pipeline (US-002) for all `*.java` files of a
local repository, using the model profile from `review-agent.toml` (US-003).

## Principles

- The complete process runs in one command; internally every phase starts with a
  fresh context.
- The model has no skills and no tools; the complete task is part of the initial
  prompt of each chunk.
- Each chunk prompt contains: system prompt + `docs/JAVA.md` + the chunk files.
  It does NOT contain AGENTS.md or skill instructions.
- API keys are never passed to the model and never stored in the repository.
- Never modify the repository under review.

## Inputs

- Repository path (ask the user when it is not provided).
- `docs/JAVA.md` — review-specific Java knowledge (read automatically by the CLI).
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
   java -jar build/libs/review-agent.jar --mode java [--profile local|company] <repository>
   ```

3. Report `results/java/merged.json` to the user, including the number of
   findings and any `chunk_errors` or `files_skipped`.

## Result files

- `results/java/aggregation.json` — collected files
- `results/java/chunks/plan.json` — chunk plan
- `results/java/chunks/chunk-NNN.json` — per-chunk results
- `results/java/merged.json` — final merged result
