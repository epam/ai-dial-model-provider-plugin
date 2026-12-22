package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.Routes;
import com.epam.aidial.provider.credentials.GoogleTokenSource;
import com.epam.aidial.provider.defined.ApiDefinitions;
import com.epam.aidial.provider.defined.DefinedApiRoutes;
import com.epam.aidial.provider.defined.Vendors;
import com.epam.aidial.provider.upstream.UpstreamClient;
import java.time.Clock;
import java.util.List;

/** The defined APIs of the vertexai plugin: Gemini Decisions from Vertex AI and from the Gemini API platform. */
public final class VertexAiDefinedApis {

    private VertexAiDefinedApis() {}

    static Vendors<VertexAddress> geminiDecisionsVendors(Config config, GoogleTokenSource google) {
        return new Vendors<>(
                "vertexai", VertexAddress::of, List.of(new VertexAiVendor(config, google), new GenAiPlatformVendor()));
    }

    public static Routes routes(
            String prefix, Config config, UpstreamClient client, GoogleTokenSource google, Clock clock) {
        return Routes.of(new DefinedApiRoutes(
                prefix,
                ApiDefinitions.GEMINI_DECISIONS,
                geminiDecisionsVendors(config, google),
                client,
                new GoogleErrors(config.vertexai().maxConnections().orElse(0)),
                clock));
    }
}
