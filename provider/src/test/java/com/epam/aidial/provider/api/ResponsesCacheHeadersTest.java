package com.epam.aidial.provider.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.epam.aidial.provider.api.CacheHeaders.ResponsesCacheHeaders;
import io.vertx.core.MultiMap;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResponsesCacheHeadersTest {

    /** Tools 0 and 2 of the request are the Messages request's tools 0 and 1; system: instructions, then input[3]. */
    private static ResponsesCacheHeaders headers(boolean asked) {
        return new ResponsesCacheHeaders(
                List.of(0, 2), List.of(-1, 3), List.of(new int[] {4, 4, 5}, new int[] {-1}, new int[] {6, 6}), asked);
    }

    private static MultiMap answer(String path) {
        return MultiMap.caseInsensitiveMultiMap()
                .set(CacheHeaders.BREAKPOINT, path)
                .set(CacheHeaders.EXPIRE_AT, "1300");
    }

    private static MultiMap client(ResponsesCacheHeaders headers, String path) {
        var out = MultiMap.caseInsensitiveMultiMap();
        headers.toClient(answer(path), out);
        return out;
    }

    @Test
    void blockIsInputItemItCameFrom() {
        MultiMap out = client(headers(true), "prefix.body.messages[0].content[2]");
        assertEquals("prefix.body.input[5]", out.get(CacheHeaders.BREAKPOINT));
        assertEquals("1300", out.get(CacheHeaders.EXPIRE_AT));
    }

    @Test
    void blockOfNoItemIsNearestOneBefore() {
        assertEquals(
                "prefix.body.input[5]",
                client(headers(true), "prefix.body.messages[1].content[0]").get(CacheHeaders.BREAKPOINT));
    }

    @Test
    void systemAndToolsKeepTheirPlaceInTheRequest() {
        assertEquals(
                "prefix.body.instructions[0]",
                client(headers(true), "prefix.body.system[0]").get(CacheHeaders.BREAKPOINT));
        assertEquals(
                "prefix.body.input[3]",
                client(headers(true), "prefix.body.system[1]").get(CacheHeaders.BREAKPOINT));
        assertEquals(
                "prefix.body.tools[2]",
                client(headers(true), "prefix.body.tools[1]").get(CacheHeaders.BREAKPOINT));
    }

    @Test
    void pathThatNamesNothingIsLeftOutWithItsExpiry() {
        for (String path : new String[] {
            "prefix.body.messages[3].content[0]", "prefix.body.tools[2]", "prefix.body.system[2]", "garbage"
        }) {
            MultiMap out = client(headers(true), path);
            assertFalse(out.contains(CacheHeaders.BREAKPOINT), path);
            assertFalse(out.contains(CacheHeaders.EXPIRE_AT), path);
        }
    }

    @Test
    void clientIsToldOfBreakpointOnlyIfItAsked() {
        assertFalse(client(headers(false), "prefix.body.messages[0].content[0]").contains(CacheHeaders.BREAKPOINT));
    }

    @Test
    void theRequestsOwnPathIsNotSentUpstream() {
        MultiMap upstream = MultiMap.caseInsensitiveMultiMap().set(CacheHeaders.BREAKPOINT, "prefix.body.input[0]");
        headers(true).toUpstream(upstream);
        assertFalse(upstream.contains(CacheHeaders.BREAKPOINT));
    }
}
