package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ErrorCodesTest {

    /** Claude Code compacts the conversation on a message that starts with these words: they must not change. */
    @Test
    void promptTooLongIsTheWordsClaudeCodeMatches() {
        assertEquals("prompt is too long", ErrorCodes.PROMPT_TOO_LONG);
        assertEquals(
                new ErrorCodes.ClientError(400, "prompt is too long: big"), ErrorCodes.clientError(413, "", "big"));
    }
}
