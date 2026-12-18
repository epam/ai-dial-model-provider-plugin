package com.epam.aidial.provider.upstream;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Optional;

public enum BedrockClient {
    @JsonProperty("legacy")
    LEGACY("legacy", "bedrock"),

    @JsonProperty("mantle")
    MANTLE("mantle", "bedrock-mantle");

    private final String setting;
    private final String service;

    BedrockClient(String setting, String service) {
        this.setting = setting;
        this.service = service;
    }

    public String setting() {
        return setting;
    }

    public String service() {
        return service;
    }

    public static Optional<BedrockClient> fromSetting(String setting) {
        for (BedrockClient client : values()) {
            if (client.setting.equals(setting)) {
                return Optional.of(client);
            }
        }
        return Optional.empty();
    }
}
