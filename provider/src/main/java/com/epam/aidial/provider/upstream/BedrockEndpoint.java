package com.epam.aidial.provider.upstream;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum BedrockEndpoint {
    @JsonProperty("bedrock-runtime")
    BEDROCK_RUNTIME,
    @JsonProperty("bedrock-mantle")
    BEDROCK_MANTLE
}
