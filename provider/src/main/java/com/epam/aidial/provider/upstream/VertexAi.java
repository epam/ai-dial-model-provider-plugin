package com.epam.aidial.provider.upstream;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class VertexAi {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");

    private VertexAi() {}

    /** The region becomes a part of the host name and of the path, so nothing that could redirect the request fits. */
    public static boolean isRegion(String region) {
        return REGION.matcher(region).matches();
    }

    public static String baseUrl(String region) {
        return switch (region) {
            case "global" -> "https://aiplatform.googleapis.com/v1";
            case "us", "eu" -> "https://aiplatform." + region + ".rep.googleapis.com/v1";
            default -> "https://" + region + "-aiplatform.googleapis.com/v1";
        };
    }

    public static String messagesBaseUrl(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/anthropic/models";
    }

    public static String responsesBaseUrl(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/openai/v1";
    }

    private static String publishers(@Nullable String baseUrl, String project, String region) {
        var base = baseUrl == null || baseUrl.isEmpty() ? baseUrl(region) : baseUrl;
        return base + "/projects/" + project + "/locations/" + region + "/publishers";
    }
}
