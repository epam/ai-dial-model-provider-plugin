package com.epam.aidial.provider.upstream;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class VertexAi {

    private static final Pattern REGION = Pattern.compile("[a-z0-9-]+");
    private static final Pattern HOST = Pattern.compile(
            "(?:[a-z0-9-]+-)?aiplatform\\.googleapis\\.com|aiplatform\\.[a-z0-9-]+\\.rep\\.googleapis\\.com");

    private VertexAi() {}

    /** Where Vertex AI is called: the region and the project. */
    public record Location(String region, String project) {

        /**
         * The region and the project of the extra data, else of the settings.
         *
         * @throws UpstreamRefusedException when neither the extra data nor the settings have one
         */
        public static Location of(
                @Nullable String region, @Nullable String project, String defaultRegion, String defaultProject) {
            var location = new Location(
                    region == null || region.isEmpty() ? defaultRegion : region,
                    project == null || project.isEmpty() ? defaultProject : project);
            if (location.region().isEmpty()) {
                throw UpstreamRefusedException.misconfigured(
                        "no region in X-Upstream-Extra-Data or GCP_DEFAULT_REGION");
            }
            if (location.project().isEmpty()) {
                throw UpstreamRefusedException.misconfigured("no project in X-Upstream-Extra-Data or GCP_PROJECT_ID");
            }
            return location;
        }
    }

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
    public static String baseUrl(@Nullable String baseUrl, Location location) {
        var base = baseUrl == null || baseUrl.isEmpty() ? baseUrl(location.region()) : baseUrl;
        return base + "/projects/" + location.project() + "/locations/" + location.region();
    }

    public static String anthropicBaseUrl(@Nullable String baseUrl, Location location) {
        return baseUrl(baseUrl, location) + "/publishers/anthropic/models";
    }

    public static String openaiBaseUrl(@Nullable String baseUrl, Location location) {
        return baseUrl(baseUrl, location) + "/publishers/openai/v1";
    }

    /** Whether the host is one of Vertex AI's: the global, a regional and a multi-regional one. */
    public static boolean isHost(String host) {
        return HOST.matcher(host).matches();
    }
}
