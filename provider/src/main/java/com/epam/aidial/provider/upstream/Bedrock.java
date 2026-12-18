package com.epam.aidial.provider.upstream;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class Bedrock {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");
    private static final Pattern MANTLE_URL =
            Pattern.compile("^https?://bedrock-mantle\\.([a-z0-9-]+)\\.api\\.aws(?:/.*)?$");
    private static final Pattern RUNTIME_URL =
            Pattern.compile("^https?://bedrock-runtime\\.([a-z0-9-]+)\\.amazonaws\\.com(?:/.*)?$");

    private Bedrock() {}

    /** The endpoint and the region a URL of Bedrock points at. */
    public record Location(BedrockEndpoint endpoint, String region) {}

    /**
     * The region becomes a part of the host name, so nothing that could redirect the request fits. A missing or an
     * empty one is no such thing: it is left to the settings.
     */
    public static boolean isRegion(@Nullable String region) {
        return region == null || region.isEmpty() || REGION.matcher(region).matches();
    }

    /** Null when the URL is neither of Bedrock Mantle nor of Bedrock Runtime. */
    public static @Nullable Location locate(String url) {
        Matcher m = MANTLE_URL.matcher(url);
        if (m.matches()) {
            return new Location(BedrockEndpoint.BEDROCK_MANTLE, m.group(1));
        }
        m = RUNTIME_URL.matcher(url);
        if (m.matches()) {
            return new Location(BedrockEndpoint.BEDROCK_RUNTIME, m.group(1));
        }
        return null;
    }

    public static String runtimeUrl(String region) {
        return "https://bedrock-runtime." + region + ".amazonaws.com";
    }

    public static String mantleUrl(String region) {
        return "https://bedrock-mantle." + region + ".api.aws";
    }

    /** The base URL of the OpenAI API of the endpoint. */
    public static String openaiBaseUrl(BedrockEndpoint endpoint, String region) {
        return switch (endpoint) {
            case BEDROCK_RUNTIME -> runtimeUrl(region) + "/openai/v1";
            case BEDROCK_MANTLE -> mantleUrl(region) + "/openai/v1";
        };
    }
}
