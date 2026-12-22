package com.epam.aidial.provider.defined;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The cases of http-tests/cases/openai-decisions/decisions/cache show the headers; this is the rule behind them. */
class DecisionsCachingTest {

    private final Caching caching = ApiDefinitions.OPENAI_DECISIONS.caching();

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theBreakpointIsTheLastInputItemWithTheTtlOfThirtyMinutes() {
        var breakpoint = caching.breakpoint(bytes("{\"input\":[1,2,3]}"));

        assertEquals("prefix.body.input[2]", breakpoint.path().value());
        assertEquals(30 * 60, breakpoint.ttlSeconds());
    }

    @Test
    void stringInputIsOneItem() {
        assertEquals(
                "prefix.body.input[0]",
                caching.breakpoint(bytes("{\"input\":\"hi\"}")).path().value());
    }

    @Test
    void theExplicitModeCachesUpToTheLastMarkedItemOnly() {
        var body = "{\"prompt_cache_options\":{\"mode\":\"explicit\"},\"input\":["
                + "{\"content\":[{\"prompt_cache_breakpoint\":{}}]},"
                + "{\"content\":[{\"prompt_cache_breakpoint\":{}},{\"text\":\"x\"}]},"
                + "{\"content\":[{\"text\":\"y\"}]},"
                + "{\"content\":\"z\"},"
                + "\"w\"]}";

        assertEquals(
                "prefix.body.input[1]", caching.breakpoint(bytes(body)).path().value());
    }

    @Test
    void noBreakpointWithoutAnObjectOrAnInput() {
        assertNull(caching.breakpoint(bytes("[1]")));
        assertNull(caching.breakpoint(bytes("not json")));
        assertNull(caching.breakpoint(bytes("{}")));
        assertNull(caching.breakpoint(bytes("{\"input\":[]}")));
        assertNull(caching.breakpoint(bytes("{\"input\":7}")));
    }

    @Test
    void theAnswerIsCachedWhenTokensWereReadOrWritten() {
        assertTrue(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":{\"cached_tokens\":1}}}")));
        assertTrue(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":{\"cache_write_tokens\":4000000000}}}")));
    }

    @Test
    void theAnswerIsNotCachedOtherwise() {
        assertFalse(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":{\"cached_tokens\":0}}}")));
        assertFalse(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":{\"cached_tokens\":\"1\"}}}")));
        assertFalse(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":{\"cached_tokens\":1.5}}}")));
        assertFalse(caching.cached(bytes("{\"usage\":{\"input_tokens_details\":[1]}}")));
        assertFalse(caching.cached(bytes("{\"usage\":{}}")));
        assertFalse(caching.cached(bytes("{}")));
        assertFalse(caching.cached(bytes("[]")));
        assertFalse(caching.cached(bytes("")));
    }
}
