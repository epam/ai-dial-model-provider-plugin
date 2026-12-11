package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.InterfaceType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The encrypted reasoning item of the Responses API, as the {@code signature} of an Anthropic thinking block (or the
 * {@code data} of a redacted one) that carries it to the next turn:
 * {@code {"dial_translator_reasoning_wrapper":{"version":2,"interface":"openaiResponses","id":"rs_1",
 * "encrypted_content":"..."}}}. Only a signature of this shape can be replayed; any other, a Claude one for instance, is
 * not a reasoning item another provider can use. The {@code interface} may be missing, as it was before it was
 * written. The mirror of {@link MessagesReasoningWrapper}.
 */
record ResponsesReasoningWrapper(String id, String encryptedContent) {

    private static final int VERSION = 2;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Payload(
            int version,
            @JsonProperty("interface") @Nullable InterfaceType interfaceType,
            @Nullable String id,
            @JsonProperty("encrypted_content") @Nullable String encryptedContent) {}

    String encode() {
        return WrapperJson.write(new Payload(VERSION, InterfaceType.OPENAI_RESPONSES, id, encryptedContent));
    }

    /** Empty for anything that is not a wrapper of this version, whatever else it is. */
    static Optional<ResponsesReasoningWrapper> decode(String signature) {
        return WrapperJson.read(signature, Payload.class)
                .filter(payload -> payload.version() == VERSION
                        && (payload.interfaceType() == null
                                || payload.interfaceType() == InterfaceType.OPENAI_RESPONSES)
                        && payload.id() != null
                        && payload.encryptedContent() != null)
                .map(payload -> new ResponsesReasoningWrapper(payload.id(), payload.encryptedContent()));
    }
}
