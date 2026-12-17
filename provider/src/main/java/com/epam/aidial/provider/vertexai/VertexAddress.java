package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.EndpointUrl;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.jspecify.annotations.Nullable;

/**
 * What the vertexai plugin reads of a request to tell upstreams apart, and to call one.
 *
 * @param endpoint X-Upstream-Endpoint, the whole URL DIAL Core means to call; null when the upstream has none, as
 *     Vertex AI's, which is built from the extra data
 * @param host     of the endpoint, in lower case; null with no endpoint
 * @param path     of the endpoint, as it is written; null with no endpoint
 * @param region   of the extra data; null when absent or empty
 * @param project  of the extra data; null when absent or empty
 * @param key      X-Upstream-Key; null for none
 */
record VertexAddress(
        @Nullable String endpoint,
        @Nullable String host,
        @Nullable String path,
        @Nullable String region,
        @Nullable String project,
        @Nullable Secret key) {

    /** Every member is optional, an unknown one is ignored: the extra data of other upstreams is read here too. */
    private record Wire(@Nullable String region, @Nullable String project) {}

    /**
     * @throws UpstreamRefusedException when the endpoint is no URL of a host, or the extra data is no JSON object of
     *     what this upstream reads, or has a region that is no Vertex AI region
     */
    static VertexAddress of(AdapterRequest request) {
        Wire extra = extraData(request);
        String endpoint = request.endpoint();
        EndpointUrl url = endpoint == null ? null : EndpointUrl.parse(endpoint);
        return new VertexAddress(
                endpoint,
                url == null ? null : url.host(),
                url == null ? null : url.path(),
                blankToNull(extra.region()),
                blankToNull(extra.project()),
                Secret.of(request.key()));
    }

    private static Wire extraData(AdapterRequest request) {
        String raw = request.headers().get(AdapterRequest.EXTRA_DATA_HEADER);
        if (raw == null || raw.isEmpty()) {
            return new Wire(null, null);
        }
        Wire wire = null;
        try {
            wire = Json.binder(Wire.class).readValue(raw);
        } catch (JsonProcessingException e) {
            // answered below, with no word of the value
        }
        if (wire == null) {
            throw UpstreamRefusedException.misconfigured(
                    AdapterRequest.EXTRA_DATA_HEADER + " is not a JSON object with the members this upstream reads");
        }
        if (wire.region() != null && !wire.region().isEmpty() && !VertexAi.isRegion(wire.region())) {
            throw UpstreamRefusedException.misconfigured(
                    AdapterRequest.EXTRA_DATA_HEADER + " has a region that is no Vertex AI region");
        }
        return wire;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
