package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.Routes;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.defined.ApiDefinitions;
import com.epam.aidial.provider.defined.DefinedApiRoutes;
import com.epam.aidial.provider.defined.Vendors;
import com.epam.aidial.provider.upstream.UpstreamClient;
import java.time.Clock;
import java.util.List;

/** The OpenAI Decisions API of the openai plugin: its vendors are Azure OpenAI and OpenAI's platform. */
public final class OpenAiDecisions {

    private OpenAiDecisions() {}

    static Vendors<UpstreamAddress> vendors(AzureAd azure) {
        return new Vendors<>("openai", UpstreamAddress::of, List.of(new AzureOpenAi(azure), new OpenAiPlatform()));
    }

    public static Routes.Group routes(String prefix, Config config, UpstreamClient client, AzureAd azure, Clock clock) {
        return new DefinedApiRoutes(
                prefix,
                ApiDefinitions.OPENAI_DECISIONS,
                vendors(azure),
                client,
                new OpenAiErrors.Failures(config.openai().maxConnections().orElse(0)),
                clock);
    }
}
