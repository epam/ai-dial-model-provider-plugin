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

/**
 * The defined APIs of the openai plugin, each with its vendors: OpenAI Decisions from Azure OpenAI and OpenAI's
 * platform, TypeSafe System One from Microsoft Foundry and TypeSafe's platform (Databricks too: a base URL and a key).
 */
public final class OpenAiDefinedApis {

    private OpenAiDefinedApis() {}

    static Vendors<UpstreamAddress> decisionsVendors(AzureAd azure) {
        return vendors(AzureVendor.openAi(azure), new PlatformVendor("OpenAI platform"));
    }

    static Vendors<UpstreamAddress> systemOneVendors(AzureAd azure) {
        return vendors(AzureVendor.foundry(azure), new PlatformVendor("TypeSafe platform"));
    }

    private static Vendors<UpstreamAddress> vendors(AzureVendor azure, PlatformVendor platform) {
        return new Vendors<>("openai", UpstreamAddress::of, List.of(azure, platform));
    }

    public static Routes routes(String prefix, Config config, UpstreamClient client, AzureAd azure, Clock clock) {
        int maxConnections = config.openai().maxConnections().orElse(0);
        return Routes.of(
                new DefinedApiRoutes(
                        prefix,
                        ApiDefinitions.OPENAI_DECISIONS,
                        decisionsVendors(azure),
                        client,
                        new OpenAiErrors.Failures(maxConnections),
                        clock),
                new DefinedApiRoutes(
                        prefix,
                        ApiDefinitions.TYPESAFE_SYSTEM_ONE,
                        systemOneVendors(azure),
                        client,
                        new TypeSafeErrors(maxConnections),
                        clock));
    }
}
