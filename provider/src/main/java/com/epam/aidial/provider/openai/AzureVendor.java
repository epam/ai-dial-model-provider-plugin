package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.defined.ApiDefinition;
import com.epam.aidial.provider.defined.Upstream;
import com.epam.aidial.provider.defined.Vendor;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import java.util.List;
import java.util.function.Function;

/**
 * An Azure resource, by its host name. It serves an API below one path of the resource ({@code /openai}, {@code
 * /providers/microsoft}). Without a key the request is signed in with an Azure AD token.
 */
final class AzureVendor implements Vendor<UpstreamAddress> {

    private static final List<String> HOST_SUFFIXES =
            List.of(".openai.azure.com", ".cognitiveservices.azure.com", ".services.ai.azure.com");

    private final String name;
    private final AzureAd azure;
    private final String mount;
    private final boolean keyInApiKeyHeader;
    private final Function<ApiDefinition, UpstreamRefusedException> wrongPath;

    private AzureVendor(
            String name,
            AzureAd azure,
            String mount,
            boolean keyInApiKeyHeader,
            Function<ApiDefinition, UpstreamRefusedException> wrongPath) {
        this.name = name;
        this.azure = azure;
        this.mount = mount;
        this.keyInApiKeyHeader = keyInApiKeyHeader;
        this.wrongPath = wrongPath;
    }

    /** Azure OpenAI at its v1 API: {@code <resource>/openai/v1/...}. The key is a bearer token. */
    static AzureVendor openAi(AzureAd azure) {
        return new AzureVendor(
                "Azure OpenAI",
                azure,
                "/openai",
                false,
                // The dated API (/openai/deployments/<name>/..., /openai/..., with an api-version) has no such API.
                api -> UpstreamRefusedException.badGateway(
                        "Only v1 API upstream endpoints are supported for " + api.name() + " deployments"));
    }

    /** Microsoft Foundry's providers: {@code <resource>/providers/microsoft/...}. The key is an {@code api-key}. */
    static AzureVendor foundry(AzureAd azure) {
        return new AzureVendor(
                "Microsoft Foundry",
                azure,
                "/providers/microsoft",
                true,
                api -> UpstreamRefusedException.invalidEndpointFormat());
    }

    static boolean isAzureHost(String host) {
        return HOST_SUFFIXES.stream().anyMatch(host::endsWith);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean claims(UpstreamAddress address) {
        return address.extra().vendor() == null && isAzureHost(address.host());
    }

    @Override
    public Upstream upstream(UpstreamAddress address, ApiDefinition api) {
        if (!address.path().endsWith(mount + api.upstreamPath())) {
            throw wrongPath.apply(api);
        }
        return new Upstream(address.endpoint(), address.headers(), context -> {
            Secret key = address.key();
            if (key == null) {
                return azure.token(context.aborted()).map(Authorizer::bearer);
            }
            return keyInApiKeyHeader ? address.headerKey("api-key", key) : address.bearerKey(key);
        });
    }
}
