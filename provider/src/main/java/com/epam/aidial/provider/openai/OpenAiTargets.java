package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.openai.UpstreamExtraData.Vendor;
import com.epam.aidial.provider.upstream.Bedrock;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.Urls;
import com.epam.aidial.provider.upstream.VertexAi;
import io.vertx.core.MultiMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class OpenAiTargets {

    private static final Pattern MANTLE_ENDPOINT =
            Pattern.compile("^https?://bedrock-mantle\\.([a-z0-9-]+)\\.api\\.aws(?:/.*)?$");
    private static final Pattern RUNTIME_ENDPOINT =
            Pattern.compile("^https?://bedrock-runtime\\.([a-z0-9-]+)\\.amazonaws\\.com(?:/.*)?$");
    private static final Pattern AZURE_DEPLOYMENT_ENDPOINT = Pattern.compile("^(.+?)/openai/deployments/(.+)$");
    private static final Pattern AZURE_ENDPOINT = Pattern.compile("^(.+?)/openai$");

    private OpenAiTargets() {}

    /** Throws {@link UpstreamRefusedException} or {@link InvalidRequestException} when the request makes no client. */
    public interface Resolver {
        Target resolve(AdapterRequest request);
    }

    /**
     * The first match decides. Refusals come in this order: an extra data it rejects, a missing X-Upstream-Endpoint
     * (the GCP and AWS vendors' extra data make one), an endpoint that is no URL of the API, a versioned API without an
     * api-version.
     */
    public static Resolver openai(Config config) {
        String mantleBase = config.awsBedrockBaseUrl();
        return request -> {
            MultiMap h = request.headers();
            var extra = UpstreamExtraData.of(h);
            var base = baseUrl(request, extra, config);
            MultiMap headers = extra.proxied(h);
            if (extra.vendor() == UpstreamExtraData.Vendor.ALIBABA_CLOUD) {
                // Alibaba Cloud's Responses API has no cache_control markers: caching is asked per session.
                headers.set("X-Dashscope-Session-Cache", "enable");
            }
            var shared = new Shared(headers, headers.contains("Authorization"), extra, Secret.of(request.key()));
            if (extra.vendor() == UpstreamExtraData.Vendor.GCP) {
                return shared.v1(Urls.trimTrailingSlashes(base));
            }
            Matcher m = MANTLE_ENDPOINT.matcher(base);
            if (m.matches()) {
                // Only the endpoint's region counts: its scheme and path are not used.
                String region = m.group(1);
                String url = mantleBase.isEmpty() ? Bedrock.mantleBaseUrl(region) : mantleBase;
                return shared.bedrock(url, new Target.Bedrock(Target.BedrockApi.MANTLE, region));
            }
            m = RUNTIME_ENDPOINT.matcher(base);
            if (m.matches()) {
                return shared.bedrock(
                        Urls.trimTrailingSlashes(base), new Target.Bedrock(Target.BedrockApi.RUNTIME, m.group(1)));
            }
            m = AZURE_DEPLOYMENT_ENDPOINT.matcher(base);
            if (!m.matches()) {
                m = AZURE_ENDPOINT.matcher(base);
            }
            if (!m.matches()) {
                return shared.v1(Urls.trimTrailingSlashes(base));
            }
            // A name that repeats keeps its last value. The SDK leaves the deployment out of a /responses URL.
            return shared.azure(Urls.trimTrailingSlashes(m.group(1)) + "/openai", request.requiredApiVersion());
        };
    }

    private static String baseUrl(AdapterRequest request, UpstreamExtraData extra, Config config) {
        var endpoint = request.endpoint();
        if (endpoint != null) {
            if (!endpoint.endsWith(Endpoint.PATH)) {
                throw UpstreamRefusedException.invalidEndpointFormat();
            }
            return endpoint.substring(0, endpoint.length() - Endpoint.PATH.length());
        }
        var gcp = gcpBaseUrl(extra, config);
        if (gcp != null) {
            return gcp;
        }
        var aws = awsBaseUrl(extra, config);
        if (aws != null) {
            return aws;
        }
        throw UpstreamRefusedException.missingEndpoint();
    }

    /** Bedrock Runtime or Mantle, in the region and the endpoint of the extra data or of the settings. */
    private static @Nullable String awsBaseUrl(UpstreamExtraData extra, Config config) {
        if (extra.vendor() != Vendor.AWS) {
            return null;
        }
        String region = orElse(extra.region(), orElse(config.awsDefaultRegion(), ""));
        if (region.isEmpty()) {
            throw UpstreamRefusedException.misconfigured("no region in X-Upstream-Extra-Data or AWS_DEFAULT_REGION");
        }
        var endpoint = extra.endpoint() != null ? extra.endpoint() : config.awsDefaultEndpoint();
        return Bedrock.baseUrl(endpoint, region);
    }

    /** The Responses API of GPT on Vertex AI, in the location and the project of the extra data or of the settings. */
    private static @Nullable String gcpBaseUrl(UpstreamExtraData extra, Config config) {
        if (extra.vendor() != Vendor.GCP) {
            return null;
        }
        String location = orElse(extra.region(), config.gcpDefaultRegion());
        String project = orElse(extra.project(), config.gcpProjectId());
        if (location.isEmpty()) {
            throw UpstreamRefusedException.misconfigured("no region in X-Upstream-Extra-Data or GCP_DEFAULT_REGION");
        }
        if (project.isEmpty()) {
            throw UpstreamRefusedException.misconfigured("no project in X-Upstream-Extra-Data or GCP_PROJECT_ID");
        }
        return VertexAi.responsesBaseUrl(config.anthropicVertexBaseUrl(), project, location);
    }

    private static String orElse(@Nullable String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private record Shared(MultiMap headers, boolean proxiedAuth, UpstreamExtraData extra, @Nullable Secret key) {

        Target bedrock(String baseUrl, Target.Bedrock bedrock) {
            return new Target(baseUrl, false, null, headers, proxiedAuth, extra, key, bedrock);
        }

        Target v1(String baseUrl) {
            return new Target(baseUrl, false, null, headers, proxiedAuth, extra, key, null);
        }

        Target azure(String baseUrl, String version) {
            return new Target(baseUrl, true, version, headers, proxiedAuth, extra, key, null);
        }
    }
}
