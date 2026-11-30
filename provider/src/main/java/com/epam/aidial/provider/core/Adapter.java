package com.epam.aidial.provider.core;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;

public enum Adapter {
    @JsonProperty("openai")
    OPENAI,
    @JsonProperty("vertexai")
    VERTEXAI,
    @JsonProperty("bedrock")
    BEDROCK;

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
