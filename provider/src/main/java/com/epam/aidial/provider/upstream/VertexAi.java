package com.epam.aidial.provider.upstream;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class VertexAi {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");
    private static final Pattern HOST = Pattern.compile(
            "(?:[a-z0-9-]+-)?aiplatform\\.googleapis\\.com|aiplatform\\.[a-z0-9-]+\\.rep\\.googleapis\\.com");

    private VertexAi() {}

    /**
     * The region becomes a part of the host name and of the path, so nothing that could redirect the request fits. A
     * missing or an empty one is no such thing: it is left to the settings.
     */
    public static boolean isRegion(@Nullable String region) {
        return region == null || region.isEmpty() || REGION.matcher(region).matches();
    }

    public static String baseUrl(String region) {
        return switch (region) {
            case "global" -> "https://aiplatform.googleapis.com/v1";
            case "us", "eu" -> "https://aiplatform." + region + ".rep.googleapis.com/v1";
            default -> "https://" + region + "-aiplatform.googleapis.com/v1";
        };
    }

    /** What the APIs of a location are below: {@code .../projects/<project>/locations/<region>}. */
    public static String baseUrl(@Nullable String baseUrl, String project, String region) {
        var base = baseUrl == null || baseUrl.isEmpty() ? baseUrl(region) : baseUrl;
        return base + "/projects/" + project + "/locations/" + region;
    }

    public static String anthropicBaseUrl(@Nullable String baseUrl, String project, String region) {
        return baseUrl(baseUrl, project, region) + "/publishers/anthropic/models";
    }

    public static String openaiBaseUrl(@Nullable String baseUrl, String project, String region) {
        return baseUrl(baseUrl, project, region) + "/publishers/openai/v1";
    }

    /** Whether the host is one of Vertex AI's: the global, a regional and a multi-regional one. */
    public static boolean isHost(String host) {
        return HOST.matcher(host).matches();
    }
}
