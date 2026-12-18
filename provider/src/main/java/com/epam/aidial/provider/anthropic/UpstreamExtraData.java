package com.epam.aidial.provider.anthropic;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.AwsExtraData;
import com.epam.aidial.provider.credentials.ExtraData;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import org.jspecify.annotations.Nullable;

final class UpstreamExtraData {

    private UpstreamExtraData() {}

    /** A JSON null for the region or the Claude client is rejected. */
    record Bedrock(@Nullable String region, @Nullable String claudeClient, AwsExtraData aws) {

        /** Bound by fields, so that an absent member is no null. */
        static final class Wire {

            @JsonProperty("region")
            @JsonSetter(nulls = Nulls.FAIL)
            @Nullable
            String region;

            @JsonProperty("claude_client")
            @JsonSetter(nulls = Nulls.FAIL)
            @Nullable
            String claudeClient;
        }

        static Bedrock of(AdapterRequest request) {
            var wire = ExtraData.read(request, Wire.class, Wire::new);
            return new Bedrock(
                    wire.region,
                    wire.claudeClient,
                    ExtraData.read(request, AwsExtraData.class, () -> AwsExtraData.NONE));
        }
    }
}
