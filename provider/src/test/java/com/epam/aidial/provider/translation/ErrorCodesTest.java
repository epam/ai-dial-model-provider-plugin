package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ErrorCodesTest {

    @Test
    void promptTooLongIsTheWordsClaudeCodeMatches() {
        assertEquals(
                new ErrorCodes.ClientError(400, "prompt is too long: big"), ErrorCodes.clientError(413, "", "big"));
    }
}
