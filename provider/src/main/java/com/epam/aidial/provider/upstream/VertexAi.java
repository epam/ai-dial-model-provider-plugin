package com.epam.aidial.provider.upstream;

import org.jspecify.annotations.Nullable;

public final class VertexAi {

    private VertexAi() {}

    public static String baseUrl(String region) {
        return switch (region) {
            case "global" -> "https://aiplatform.googleapis.com/v1";
            case "us", "eu" -> "https://aiplatform." + region + ".rep.googleapis.com/v1";
            default -> "https://" + region + "-aiplatform.googleapis.com/v1";
        };
    }

    public static String messagesEndpoint(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/anthropic/models";
    }

    public static String responsesEndpoint(@Nullable String baseUrl, String project, String region) {
        return publishers(baseUrl, project, region) + "/openai/v1/responses";
    }

    private static String publishers(@Nullable String baseUrl, String project, String region) {
        var base = baseUrl == null || baseUrl.isEmpty() ? baseUrl(region) : baseUrl;
        return base + "/projects/" + project + "/locations/" + region + "/publishers";
    }
}
