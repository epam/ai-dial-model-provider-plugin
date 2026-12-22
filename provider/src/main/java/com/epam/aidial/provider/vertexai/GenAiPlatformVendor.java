package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.defined.ApiDefinition;
import com.epam.aidial.provider.defined.Upstream;
import com.epam.aidial.provider.defined.Vendor;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;

/**
 * Google's Gemini API ({@code generativelanguage.googleapis.com}), and any server that speaks it at a base URL: an
 * endpoint on a host that is not Vertex AI's. The key is the API key, which the platform takes in {@code
 * x-goog-api-key} and nothing else stands in for.
 */
final class GenAiPlatformVendor implements Vendor<VertexAddress> {

    @Override
    public String name() {
        return "Gemini API platform";
    }

    @Override
    public boolean claims(VertexAddress address) {
        return address.host() != null && !VertexAi.isHost(address.host());
    }

    @Override
    public Upstream upstream(VertexAddress address, ApiDefinition api) {
        if (!address.path().endsWith(api.upstreamPath())) {
            throw UpstreamRefusedException.invalidEndpointFormat();
        }
        return new Upstream(address.endpoint(), MultiMap.caseInsensitiveMultiMap(), context -> {
            Secret key = address.key();
            if (key == null) {
                return Future.failedFuture(UpstreamRefusedException.missingKey());
            }
            if (key.value().isEmpty()) {
                return Future.failedFuture(UpstreamRefusedException.misconfigured("The API key is empty"));
            }
            return Future.succeededFuture(Authorizer.header("x-goog-api-key", key));
        });
    }
}
