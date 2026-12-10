package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TokenEstimatorTest {
    @Test
    public void emptyTextHasNoTokens() {
        assertEquals(0, TokenEstimator.estimate(null));
        assertEquals(0, TokenEstimator.estimate(""));
    }

    @Test
    public void shortWordsAreNotCollapsedIntoOneToken() {
        assertTrue(TokenEstimator.estimate("a b c") >= 3);
        assertTrue(TokenEstimator.estimate("{}[]") >= 4);
    }

    @Test
    public void cyrillicIsDenserThanLatin() {
        int latin = TokenEstimator.estimate("hello world");
        int cyrillic = TokenEstimator.estimate("Привет мир");
        assertTrue(latin > 0);
        assertTrue(cyrillic >= latin);
    }
}
