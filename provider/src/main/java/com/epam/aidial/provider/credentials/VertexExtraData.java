package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/** The region and the project of Vertex AI. An empty string or a JSON null is as absent. */
public final class VertexExtraData {

    @JsonProperty("region")
    @Nullable
    private String region;

    @JsonProperty("project")
    @Nullable
    private String project;

    /**
     * @throws UpstreamRefusedException when the extra data is no JSON object of what Vertex AI reads, or has a region
     *     that is no Vertex AI region
     */
    public static VertexExtraData of(AdapterRequest request) {
        var vertex = ExtraData.read(request, VertexExtraData.class, VertexExtraData::new);
        if (!VertexAi.isRegion(vertex.region)) {
            throw UpstreamRefusedException.misconfigured(
                    AdapterRequest.EXTRA_DATA_HEADER + " has a region that is no Vertex AI region");
        }
        return vertex;
    }

    public String regionOr(String defaultValue) {
        return region == null || region.isEmpty() ? defaultValue : region;
    }

    public String projectOr(String defaultValue) {
        return project == null || project.isEmpty() ? defaultValue : project;
    }
}
