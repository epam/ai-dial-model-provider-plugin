package com.epam.aidial.provider.plugin;

import com.epam.aidial.provider.api.ConfigException;
import com.epam.aidial.provider.api.ConfigException.Source;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * A translator entry's settings: the direction of the translation, which says what the translator accepts and what it
 * converts to, and what that translator needs besides. The direction is required, and no setting that the
 * direction does not have is accepted, as a setting the translator does not read is a mistake in the entry.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "direction")
@JsonSubTypes({
    @JsonSubTypes.Type(
            value = TranslatorSettings.MessagesToResponses.class,
            name = "anthropicMessagesToOpenaiResponses"),
    @JsonSubTypes.Type(
            value = TranslatorSettings.ResponsesToMessages.class,
            name = "openaiResponsesToAnthropicMessages")
})
sealed interface TranslatorSettings {

    @JsonClassDescription(
            "A translator that serves the Anthropic Messages API for a model that has the OpenAI Responses API.")
    record MessagesToResponses() implements TranslatorSettings {}

    @JsonClassDescription(
            "A translator that serves the OpenAI Responses API for a model that has the Anthropic Messages API.")
    record ResponsesToMessages(
            @JsonProperty(value = "MAX_OUTPUT_TOKENS", required = true)
                    @JsonPropertyDescription(
                            "The max_tokens of the Messages request for a Responses request that sets no max_output_tokens: the Messages API requires one.")
                    int maxOutputTokens)
            implements TranslatorSettings {

        public ResponsesToMessages {
            if (maxOutputTokens < 1) {
                throw new ConfigException(
                        Source.PLUGIN_SETTINGS, "MAX_OUTPUT_TOKENS", "MAX_OUTPUT_TOKENS must be positive");
            }
        }
    }
}
