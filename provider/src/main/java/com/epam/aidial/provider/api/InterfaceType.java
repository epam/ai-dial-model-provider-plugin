package com.epam.aidial.provider.api;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The APIs a model is served through. A subset of the interfaces of DIAL Core's {@code InterfaceType}
 * ({@code config/src/main/java/com/epam/aidial/core/config/InterfaceType.java}): the names are reused for convenience,
 * with no logic linking the two.
 */
public enum InterfaceType {
    OPENAI_RESPONSES("openaiResponses", "Responses API"),
    ANTHROPIC_MESSAGES("anthropicMessages", "Messages API");

    private final String value;
    private final String apiName;

    InterfaceType(String value, String apiName) {
        this.value = value;
        this.apiName = apiName;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /** What the messages that speak of the API call it. */
    public String apiName() {
        return apiName;
    }
}
