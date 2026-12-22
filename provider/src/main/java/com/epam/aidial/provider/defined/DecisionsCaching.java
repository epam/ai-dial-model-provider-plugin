package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.BodyPath;
import com.epam.aidial.provider.api.CacheBreakpoint;
import com.epam.aidial.provider.json.Json;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The cache of OpenAI Decisions, by the items of {@code input}. Its only TTL, {@code prompt_cache_options.ttl}, is 30
 * minutes: https://developers.openai.com/api/reference/resources/decisions/methods/create
 */
final class DecisionsCaching implements Caching {

    private static final int TTL_SECONDS = 30 * 60;

    @Override
    public @Nullable CacheBreakpoint breakpoint(byte[] request) {
        if (!(Json.parseOrNull(request) instanceof Map<?, ?> body)) {
            return null;
        }
        Object input = body.get("input");
        int item = isExplicit(body) ? lastMarkedItem(input) : lastItem(input);
        return item < 0
                ? null
                : new CacheBreakpoint(BodyPath.ROOT.member("input").index(item), TTL_SECONDS);
    }

    @Override
    public boolean cached(byte[] answer) {
        return Json.parseOrNull(answer) instanceof Map<?, ?> body
                && body.get("usage") instanceof Map<?, ?> usage
                && usage.get("input_tokens_details") instanceof Map<?, ?> details
                && (positive(details.get("cached_tokens")) || positive(details.get("cache_write_tokens")));
    }

    private static boolean positive(@Nullable Object tokens) {
        return (tokens instanceof Integer || tokens instanceof Long) && ((Number) tokens).longValue() > 0;
    }

    private static boolean isExplicit(Map<?, ?> body) {
        return body.get("prompt_cache_options") instanceof Map<?, ?> options && "explicit".equals(options.get("mode"));
    }

    /** A string is one item, as DIAL Core hashes it. -1 for none. */
    private static int lastItem(@Nullable Object input) {
        return switch (input) {
            case String ignored -> 0;
            case List<?> items -> items.size() - 1;
            case null, default -> -1;
        };
    }

    /** The explicit mode caches nothing but up to the last item that has a marked part. -1 for none. */
    private static int lastMarkedItem(@Nullable Object input) {
        if (!(input instanceof List<?> items)) {
            return -1;
        }
        for (var i = items.size() - 1; i >= 0; i--) {
            if (items.get(i) instanceof Map<?, ?> item
                    && item.get("content") instanceof List<?> parts
                    && parts.stream()
                            .anyMatch(
                                    part -> part instanceof Map<?, ?> p && p.containsKey("prompt_cache_breakpoint"))) {
                return i;
            }
        }
        return -1;
    }
}
