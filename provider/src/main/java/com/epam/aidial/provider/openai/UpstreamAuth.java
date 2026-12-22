package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.AwsCredentials;
import com.epam.aidial.provider.credentials.AwsSessionTags;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.credentials.GoogleTokenSource;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import java.time.Clock;
import java.util.Set;
import org.jspecify.annotations.Nullable;

final class UpstreamAuth {

    static final String MISSING_CREDENTIALS = "Missing credentials. Please pass an `api_key`, "
            + "`workload_identity`, `admin_api_key`, or set the `OPENAI_API_KEY` or `OPENAI_ADMIN_KEY` environment "
            + "variable.";

    private final AzureAd azure;
    private final GoogleTokenSource google;
    private final BedrockAuth bedrockAuth;
    private final Set<String> vllmDeployments;

    UpstreamAuth(
            Config config,
            AzureAd azure,
            GoogleTokenSource google,
            AwsCredentials aws,
            AwsSessionTags sessionTags,
            Clock clock) {
        this.azure = azure;
        this.google = google;
        this.bedrockAuth = new BedrockAuth(config, aws, sessionTags, clock);
        this.vllmDeployments = config.vllmDeployments();
    }

    /**
     * An empty key is a key, except on Bedrock, where it takes the default chain: the SDK clients take an empty key
     * for none and fail to be made with it (a 500).
     *
     * @param model null when absent or on an endpoint without a body
     */
    Future<Authorizer> credentials(RequestContext ctx, Target t, MultiMap clientHeaders, @Nullable String model) {
        Secret key = t.key();
        if (key != null && key.value().isEmpty()) {
            return t.bedrock() != null
                    ? bedrockAuth.credentials(ctx, t, BedrockAuth.Key.EMPTY, null, clientHeaders)
                    : Future.failedFuture(UpstreamRefusedException.misconfigured(MISSING_CREDENTIALS));
        }
        if (key != null) {
            return Future.succeededFuture(
                    t.versioned() ? Authorizer.header("Api-Key", key) : Authorizer.bearer(key.value()));
        }
        if (t.extra().vendor() == UpstreamExtraData.Vendor.ALIBABA_CLOUD
                || t.bedrock() == null
                        && (vllmModel(model) || !t.versioned() && t.baseUrl().contains("api.openai.com"))) {
            return Future.failedFuture(UpstreamRefusedException.missingKey());
        }
        if (t.bedrock() != null) {
            return bedrockAuth.credentials(ctx, t, BedrockAuth.Key.UNSET, model, clientHeaders);
        }
        if (t.extra().vendor() == UpstreamExtraData.Vendor.GCP) {
            return google.token(ctx.aborted()).map(Authorizer::bearer);
        }
        return azure.token(ctx.aborted()).map(Authorizer::bearer);
    }

    private boolean vllmModel(@Nullable String model) {
        return model != null && vllmDeployments.contains(model);
    }
}
