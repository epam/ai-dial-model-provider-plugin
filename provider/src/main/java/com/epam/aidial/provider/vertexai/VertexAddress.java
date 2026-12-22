package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.credentials.VertexExtraData;
import com.epam.aidial.provider.upstream.EndpointUrl;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import org.jspecify.annotations.Nullable;

/**
 * What the vertexai plugin reads of a request to tell upstreams apart, and to call one.
 *
 * @param endpoint X-Upstream-Endpoint, the whole URL DIAL Core means to call; null when the upstream has none, as
 *     Vertex AI's, which is built from the extra data
 * @param host     of the endpoint, in lower case; null with no endpoint
 * @param path     of the endpoint, as it is written; null with no endpoint
 * @param extra    the region and the project of X-Upstream-Extra-Data
 * @param key      X-Upstream-Key; null for none
 */
record VertexAddress(
        @Nullable String endpoint,
        @Nullable String host,
        @Nullable String path,
        VertexExtraData extra,
        @Nullable Secret key) {

    /**
     * @throws UpstreamRefusedException when the endpoint is no URL of a host, or the extra data is no JSON object of
     *     what this upstream reads, or has a region that is no Vertex AI region
     */
    static VertexAddress of(AdapterRequest request) {
        var extra = VertexExtraData.of(request);
        String endpoint = request.endpoint();
        EndpointUrl url = endpoint == null ? null : EndpointUrl.parse(endpoint);
        return new VertexAddress(
                endpoint,
                url == null ? null : url.host(),
                url == null ? null : url.path(),
                extra,
                Secret.of(request.key()));
    }
}
