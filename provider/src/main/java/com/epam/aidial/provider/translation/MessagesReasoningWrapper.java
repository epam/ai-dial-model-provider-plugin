package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.InterfaceType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A thinking block of the Messages API, as the {@code encrypted_content} of a Responses API reasoning item that carries
 * it to the next turn: {@code {"dial_translator_reasoning_wrapper":{"version":1,"interface":"anthropicMessages",
 * "model":"claude-x","thinking":"...","signature":"..."}}}, or {@code "redacted"} in place of the text and the
 * signature. Only the model that signed a block can have it replayed, so the wrapper names it: a wrapper of another
 * model, or any other {@code encrypted_content} (an OpenAI one, say), is not one this translator can use. The mirror of
 * {@link ResponsesReasoningWrapper}.
 */
record MessagesReasoningWrapper(
        String model, @Nullable String thinking, @Nullable String signature, @Nullable String redacted) {

    private static final int VERSION = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Payload(
            int version,
            @JsonProperty("interface") @Nullable InterfaceType interfaceType,
            String model,
            @Nullable String thinking,
            @Nullable String signature,
            @Nullable String redacted) {}

    static MessagesReasoningWrapper signed(String model, String thinking, String signature) {
        return new MessagesReasoningWrapper(model, thinking, signature, null);
    }

    static MessagesReasoningWrapper redacted(String model, String data) {
        return new MessagesReasoningWrapper(model, null, null, data);
    }

    String encode() {
        return WrapperJson.write(
                new Payload(VERSION, InterfaceType.ANTHROPIC_MESSAGES, model, thinking, signature, redacted));
    }

    /** Empty for anything that is not a wrapper of this version for {@code model}, whatever else it is. */
    static Optional<MessagesReasoningWrapper> decode(String encryptedContent, String model) {
        return WrapperJson.read(encryptedContent, Payload.class)
                .filter(payload -> payload.version() == VERSION
                        && payload.interfaceType() == InterfaceType.ANTHROPIC_MESSAGES
                        && model.equals(payload.model())
                        && (payload.redacted() != null || payload.thinking() != null && payload.signature() != null))
                .map(payload -> new MessagesReasoningWrapper(
                        model, payload.thinking(), payload.signature(), payload.redacted()));
    }
}
