package com.epam.aidial.provider.defined;

/**
 * An API the plugin passes through whole: one JSON request, one JSON answer, no streaming. What it is does not depend
 * on who serves it, which is {@link Vendor}'s.
 *
 * @param name   what the messages that speak of the API call it, e.g. {@code OpenAI Decisions API}
 * @param family the first segment of the route DIAL Core calls, e.g. {@code openai}
 * @param path   the same below the family and below the base URL of an upstream, e.g. {@code /v1/decisions}
 */
public record ApiDefinition(String name, String family, String path, Caching caching) {

    /** Below the mount of the plugin. */
    public String clientPath() {
        return "/" + family + path;
    }

    /** Appended to the base URL of the upstream: the end of the {@code X-Upstream-Endpoint} DIAL Core sends. */
    public String upstreamPath() {
        return path;
    }
}
