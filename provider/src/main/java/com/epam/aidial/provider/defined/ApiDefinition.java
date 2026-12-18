package com.epam.aidial.provider.defined;

import java.util.List;

/**
 * An API the plugin passes through whole: one JSON request, one JSON answer, no streaming. What it is does not depend
 * on who serves it, which is {@link Vendor}'s.
 *
 * @param name   what the messages that speak of the API call it, e.g. {@code OpenAI Decisions API}
 * @param family the route DIAL Core calls below the mount of the plugin, up to the part that is common to every
 *     dialect of the API, e.g. {@code openai} or {@code gemini/v1beta}
 * @param path   the common part: the rest of the route and the end of an upstream's endpoint, e.g. {@code /decisions}
 * @param passedHeaderPrefixes the client's headers with these prefixes go upstream with no {@code headers_to_proxy}
 */
public record ApiDefinition(
        String name, String family, String path, Caching caching, List<String> passedHeaderPrefixes) {

    public ApiDefinition(String name, String family, String path, Caching caching) {
        this(name, family, path, caching, List.of());
    }

    public boolean passesHeader(String headerName) {
        return passedHeaderPrefixes.stream()
                .anyMatch(prefix -> headerName.regionMatches(true, 0, prefix, 0, prefix.length()));
    }

    /** Below the mount of the plugin. */
    public String clientPath() {
        return "/" + family + path;
    }

    /** The end of the upstream's endpoint, which is the end of the {@code X-Upstream-Endpoint} DIAL Core sends. */
    public String upstreamPath() {
        return path;
    }
}
