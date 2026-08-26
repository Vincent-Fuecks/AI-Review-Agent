package org.vf.chunked;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenEstimatorTest {

    @Test
    void emptyTextIsZeroTokens() {
        assertEquals(0, TokenEstimator.estimate(""));
        assertEquals(0, TokenEstimator.estimate(null));
    }

    @Test
    void oneTokenMinimumForNonEmptyText() {
        assertEquals(1, TokenEstimator.estimate("a"));
    }

    @Test
    void dividesCharsByFourAndRoundsUp() {
        assertEquals(1, TokenEstimator.estimate("1234"));
        assertEquals(2, TokenEstimator.estimate("12345"));
        assertEquals(3, TokenEstimator.estimate("1234567890"));
    }
}
