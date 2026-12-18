package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.GoogleTokenSource;
import com.epam.aidial.provider.defined.ApiDefinition;
import com.epam.aidial.provider.defined.Upstream;
import com.epam.aidial.provider.defined.Vendor;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;

/**
 * Google Cloud's Vertex AI, authorized with Google's credentials: the upstream with no endpoint, whose URL is built
 * from the region and the project of the extra data (else of the settings), or an endpoint on a host of Vertex AI.
 */
final class VertexAiVendor implements Vendor<VertexAddress> {

    private final String baseUrl;
    private final String defaultRegion;
    private final String defaultProject;
    private final GoogleTokenSource google;

    VertexAiVendor(Config config, GoogleTokenSource google) {
        this.baseUrl = config.anthropicVertexBaseUrl();
        this.defaultRegion = config.gcpDefaultRegion();
        this.defaultProject = config.gcpProjectId();
        this.google = google;
    }

    @Override
    public String name() {
        return "Vertex AI";
    }

    @Override
    public boolean claims(VertexAddress address) {
        return address.host() == null || VertexAi.isHost(address.host());
    }

    @Override
    public Upstream upstream(VertexAddress address, ApiDefinition api) {
        return new Upstream(
                url(address, api),
                MultiMap.caseInsensitiveMultiMap(),
                context -> Future.succeededFuture(Authorizer.bearer(() -> google.token(context.aborted()))));
    }

    private String url(VertexAddress address, ApiDefinition api) {
        if (address.endpoint() != null) {
            if (!address.path().endsWith(api.upstreamPath())) {
                throw UpstreamRefusedException.invalidEndpointFormat();
            }
            return address.endpoint();
        }
        String region = address.extra().regionOr(defaultRegion);
        String project = address.extra().projectOr(defaultProject);
        if (region.isEmpty()) {
            throw UpstreamRefusedException.misconfigured("no region in X-Upstream-Extra-Data or GCP_DEFAULT_REGION");
        }
        if (project.isEmpty()) {
            throw UpstreamRefusedException.misconfigured("no project in X-Upstream-Extra-Data or GCP_PROJECT_ID");
        }
        return VertexAi.baseUrl(baseUrl, project, region) + api.upstreamPath();
    }
}
