package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.defined.ApiDefinition;
import com.epam.aidial.provider.defined.Upstream;
import com.epam.aidial.provider.defined.Vendor;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import java.util.List;

/**
 * An Azure OpenAI resource, by its host name, at the v1 API only: {@code <resource>/openai/v1/<api path>}. Without a
 * key the request is signed in with an Azure AD token.
 */
final class AzureOpenAi implements Vendor<UpstreamAddress> {

    private static final List<String> HOST_SUFFIXES =
            List.of(".openai.azure.com", ".cognitiveservices.azure.com", ".services.ai.azure.com");

    private final AzureAd azure;

    AzureOpenAi(AzureAd azure) {
        this.azure = azure;
    }

    static boolean isAzureHost(String host) {
        return HOST_SUFFIXES.stream().anyMatch(host::endsWith);
    }

    @Override
    public String name() {
        return "Azure OpenAI";
    }

    @Override
    public boolean claims(UpstreamAddress address) {
        return address.extra().vendor() == null && isAzureHost(address.host());
    }

    @Override
    public Upstream upstream(UpstreamAddress address, ApiDefinition api) {
        // The dated API (/openai/deployments/<name>/..., /openai/..., with an api-version) has no such API.
        if (!address.path().endsWith("/openai" + api.upstreamPath())) {
            throw UpstreamRefusedException.badGateway(
                    "Only v1 API upstream endpoints are supported for " + api.name() + " deployments");
        }
        return new Upstream(address.endpoint(), address.headers(), context -> {
            var key = address.key();
            return key == null ? azure.token(context.aborted()).map(address::bearer) : address.bearerKey(key);
        });
    }
}
