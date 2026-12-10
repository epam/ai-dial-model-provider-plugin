package com.epam.aidial.provider.anthropic;

import io.vertx.core.MultiMap;
import java.util.List;
import java.util.Locale;

/** The authentication headers are added later, by {@link UpstreamAuth}. */
final class AnthropicHeaders {

    private static final String ANTHROPIC_BETA = "Anthropic-Beta";
    private static final String ANTHROPIC_VERSION = "Anthropic-Version";
    private static final String DEFAULT_VERSION = "2023-06-01"; // the SDK's default anthropic-version header

    private static final List<String> ERROR_HEADERS =
            List.of("Retry-After", "Retry-After-Ms", "Content-Type", "Content-Encoding");

    private AnthropicHeaders() {}

    /**
     * No accept-encoding is forwarded: DIAL Core reads the response of an embedded plugin as text, to find the token
     * usage and to rewrite a stream as SSE, so a compressed one is lost (a stream reaches the client empty, a whole
     * answer is not accounted). DIAL Core compresses the response for the client itself.
     */
    static MultiMap toUpstream(MultiMap client, Target target) {
        var headers = MultiMap.caseInsensitiveMultiMap();
        for (var h : client) {
            if (h.getKey().toLowerCase(Locale.ROOT).startsWith("anthropic-")) {
                headers.add(h.getKey(), h.getValue());
            }
        }
        dropUnsupportedBetas(headers, target.cloud());
        setVersion(headers, client, target);
        headers.set("Content-Type", "application/json");
        headers.set("Accept", "application/json");
        return headers;
    }

    private static void dropUnsupportedBetas(MultiMap headers, Cloud cloud) {
        List<String> sent = headers.getAll(ANTHROPIC_BETA);
        if (sent.isEmpty() || cloud.unsupportedBetas.isEmpty()) {
            return;
        }
        String kept = Stripping.dropBetas(String.join(",", sent), cloud.unsupportedBetas);
        if (kept.isEmpty()) {
            headers.remove(ANTHROPIC_BETA);
        } else {
            headers.set(ANTHROPIC_BETA, kept);
        }
    }

    /** A client's own version wins, an empty one too; there is no default when the version goes into the body. */
    private static void setVersion(MultiMap headers, MultiMap client, Target target) {
        if (!client.contains(ANTHROPIC_VERSION) && !target.versionInBody()) {
            headers.set(ANTHROPIC_VERSION, DEFAULT_VERSION);
        }
    }

    static MultiMap errorToClient(MultiMap upstream) {
        var headers = MultiMap.caseInsensitiveMultiMap();
        for (var name : ERROR_HEADERS) {
            upstream.getAll(name).forEach(value -> headers.add(name, value));
        }
        return headers;
    }

    static MultiMap successToClient(MultiMap upstream) {
        return MultiMap.caseInsensitiveMultiMap().addAll(upstream);
    }

    static MultiMap eventStreamToClient(MultiMap upstream) {
        return successToClient(upstream)
                .set("Content-Type", "text/event-stream")
                .remove("Content-Encoding");
    }
}
