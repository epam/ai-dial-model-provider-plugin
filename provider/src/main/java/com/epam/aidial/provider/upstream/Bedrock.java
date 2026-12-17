package com.epam.aidial.provider.upstream;

import java.util.regex.Pattern;

public final class Bedrock {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");

    private Bedrock() {}

    /** The region becomes a part of the host name, so nothing that could redirect the request fits. */
    public static boolean isRegion(String region) {
        return REGION.matcher(region).matches();
    }

    public static String baseUrl(BedrockEndpoint endpoint, String region) {
        return switch (endpoint) {
            case BEDROCK_RUNTIME -> runtimeBaseUrl(region);
            case BEDROCK_MANTLE -> mantleBaseUrl(region);
        };
    }

    public static String runtimeBaseUrl(String region) {
        return "https://bedrock-runtime." + region + ".amazonaws.com/openai/v1";
    }

    public static String mantleBaseUrl(String region) {
        return "https://bedrock-mantle." + region + ".api.aws/openai/v1";
    }
}
