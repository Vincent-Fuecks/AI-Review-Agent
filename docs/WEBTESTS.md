# Webtest Review Knowledge

Review-specific knowledge for the WEBTESTS mode. Apply these points when
evaluating the provided *WebTest.java files.

## Selectors
- Prefer stable, semantic selectors (id, data-testid, role) over brittle CSS/XPath chains.
- Check that selectors do not depend on implementation details or generated ids.

## Waits and timing
- Look for fixed sleeps (`Thread.sleep`) — prefer explicit waits (WebDriverWait) or polling.
- Check that pages/elements are awaited after navigation and asynchronous updates.

## Assertions
- Verify that tests assert the actual business outcome, not only intermediate states.
- Look for weak assertions (only checking page title or a log line).

## Stability and isolation
- Check that tests do not depend on each other or on a fixed execution order.
- Look for shared mutable state between tests and missing cleanup.
- Verify tests use deterministic test data and reset state where needed.

## Error handling
- Check that failures produce useful messages (expected vs. actual).
- Look for swallowed exceptions in test helpers.
