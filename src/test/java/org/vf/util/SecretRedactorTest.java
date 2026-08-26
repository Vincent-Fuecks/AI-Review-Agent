package org.vf.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SecretRedactorTest {

    @Test
    void redactsSkPrefixedKeys() {
        String text = "key=sk-12345678abcdef";
        String redacted = SecretRedactor.redact(text);
        assertEquals("key=***REDACTED***", redacted);
    }

    @Test
    void redactsBearerTokens() {
        String text = "Authorization: Bearer abcdefgh1234";
        assertEquals("Authorization: Bearer ***REDACTED***", SecretRedactor.redact(text));
    }

    @Test
    void leavesNormalTextUntouched() {
        String text = "public class Main {}";
        assertEquals(text, SecretRedactor.redact(text));
    }

    @Test
    void redactsShortSkKeys() {
        assertEquals("***REDACTED***", SecretRedactor.redact("sk-abcdefgh"));
    }
}
