package com.epam.aidial.provider.upstream;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class VertexAi {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");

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

    public static String anthropicBaseUrl(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/anthropic/models";
    }

    public static String openaiBaseUrl(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/openai/v1";
    }

    private static String publishers(@Nullable String baseUrl, String project, String region) {
        var base = baseUrl == null || baseUrl.isEmpty() ? baseUrl(region) : baseUrl;
        return base + "/projects/" + project + "/locations/" + region + "/publishers";
    }
}
