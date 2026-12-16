package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ToolCallIdNormalizerTest {

    @Test
    void anIdTheMessagesApiTakesIsKept() {
        assertEquals("call_abc-123_X", ToolCallIdNormalizer.normalize("call_abc-123_X"));
    }

    @Test
    void anyOtherIdIsAnAliasOfTheSameShapeThatIsTheSameEveryTime() {
        for (String id : new String[] {"", "call.1", "tool call", "a".repeat(80), "ключ"}) {
            String alias = ToolCallIdNormalizer.normalize(id);
            assertTrue(alias.matches("^[a-zA-Z0-9_-]{1,64}$"), alias);
            assertEquals(alias, ToolCallIdNormalizer.normalize(id));
        }
        assertNotEquals(ToolCallIdNormalizer.normalize("call.1"), ToolCallIdNormalizer.normalize("call:1"));
    }
}
