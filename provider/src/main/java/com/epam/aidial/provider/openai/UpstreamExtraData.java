package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.AwsExtraData;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.Bedrock;
import com.epam.aidial.provider.upstream.BedrockEndpoint;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectReader;
import io.vertx.core.MultiMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Unknown members are ignored, a repeated one keeps its last value. A refused extra data is a 502. */
public record UpstreamExtraData(
        List<String> headersToProxy,
        @Nullable Vendor vendor,
        @Nullable String region,
        @Nullable String project,
        @Nullable BedrockEndpoint endpoint,
        AwsExtraData aws) {

    enum Vendor {
        @JsonProperty("alibaba-cloud")
        ALIBABA_CLOUD,
        @JsonProperty("gcp")
        GCP,
        @JsonProperty("aws")
        AWS
    }

    /**
     * Every member is optional; a scalar is no string. The region and the project are the GCP vendor's, the region and
     * the endpoint the AWS vendor's.
     */
    record Wire(
            @JsonProperty("headers_to_proxy") @Nullable List<String> headersToProxy,
            @Nullable Vendor vendor,
            @Nullable String region,
            @Nullable String project,
            @Nullable BedrockEndpoint endpoint) {}

    private static final ObjectReader WIRE = Json.binder(Wire.class);
    private static final ObjectReader AWS = Json.binder(AwsExtraData.class);

    /**
     * Headers that are not proxied, whatever the extra data says. Accept-Encoding: the answer is relayed, not decoded.
     * Authorization (the token of the DIAL identity provider) and Api-Key (the DIAL API key): no DIAL credential must
     * reach an upstream, whose own credential is the X-Upstream-Key.
     */
    private static final Set<String> NOT_PROXIED = Set.of("accept-encoding", "authorization", "api-key");

    static final UpstreamExtraData NONE = new UpstreamExtraData(List.of(), null, null, null, null, AwsExtraData.NONE);

    /** NONE when absent; throws {@link UpstreamRefusedException} (502) when refused. */
    static UpstreamExtraData of(MultiMap headers) {
        String raw = headers.get(AdapterRequest.EXTRA_DATA_HEADER);
        return raw == null ? NONE : parse(raw);
    }

    /**
     * Whether the upstream is built from the extra data, so that the request needs no endpoint: the GCP vendor builds
     * the URL of the Responses API from its region and project, the AWS vendor from its region and endpoint. Extra
     * data that is refused is left to the routes.
     */
    public static boolean allowsNoEndpoint(AdapterRequest request) {
        try {
            var vendor = of(request.headers()).vendor();
            return vendor == Vendor.GCP || vendor == Vendor.AWS;
        } catch (UpstreamRefusedException e) {
            return false;
        }
    }

    MultiMap proxied(MultiMap headers) {
        var out = MultiMap.caseInsensitiveMultiMap();
        for (var name : headersToProxy) {
            String v = headers.get(name);
            if (v != null && !NOT_PROXIED.contains(name.toLowerCase(Locale.ROOT))) {
                out.set(name, v);
            }
        }
        return out;
    }

    private static UpstreamExtraData parse(String raw) {
        Wire wire;
        AwsExtraData aws;
        try {
            wire = WIRE.readValue(raw);
            aws = AWS.readValue(raw);
        } catch (JsonParseException e) {
            throw invalid("doesn't contain valid JSON");
        } catch (JsonProcessingException e) {
            throw invalid("doesn't contain the expected JSON object");
        }
        if (wire == null || aws == null) {
            throw invalid("doesn't contain the expected JSON object"); // a JSON null
        }
        var region = wire.region();
        if (wire.vendor() == Vendor.GCP && !VertexAi.isRegion(region)) {
            throw invalid("has a region that is no Vertex AI region");
        }
        if (wire.vendor() == Vendor.AWS && !Bedrock.isRegion(region)) {
            throw invalid("has a region that is no AWS region");
        }
        return new UpstreamExtraData(
                wire.headersToProxy() == null ? List.of() : wire.headersToProxy(),
                wire.vendor(),
                wire.region(),
                wire.project(),
                wire.endpoint(),
                aws);
    }

    /** No detail of the value goes into the message: it may hold AWS credentials. */
    private static UpstreamRefusedException invalid(String problem) {
        return UpstreamRefusedException.badGateway(AdapterRequest.EXTRA_DATA_HEADER + " header " + problem);
    }
}
