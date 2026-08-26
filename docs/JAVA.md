# Java Review Knowledge

Review-specific knowledge for the JAVA mode. Apply these points when evaluating
the provided Java files.

## Null handling
- Check parameters and return values for potential null.
- Look for missing null checks before method calls or field access.
- Prefer `Optional` for nullable return values where appropriate.
- Watch for `Objects.requireNonNull` misuse.

## Exceptions and error handling
- Check that exceptions are not silently swallowed (`catch (Exception e) {}`).
- Look for missing error propagation or misleading re-throws.
- Verify resources are closed (try-with-resources) for IO/streams/connections.

## Validation
- Check that public methods validate their inputs.
- Look for missing range/null/format checks on user or external data.

## Security
- Look for path traversal, command injection, SQL injection, or unsafe deserialization.
- Check that secrets/credentials are not hardcoded or logged.
- Verify input is escaped/validated before use in queries or commands.

## Concurrency
- Look for unsynchronized access to shared mutable state.
- Check for race conditions, deadlocks, and misuse of `Thread.sleep` for coordination.
- Prefer thread-safe collections where shared state is required.

## Tests
- Check whether important logic has unit tests.
- Look for missing tests for edge cases and error paths.
- Verify tests are deterministic (no sleep/timing dependencies without reason).
