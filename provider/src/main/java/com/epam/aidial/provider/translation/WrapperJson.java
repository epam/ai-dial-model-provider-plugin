package com.epam.aidial.provider.translation;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The JSON of {@link MessagesReasoningWrapper} and {@link ResponsesReasoningWrapper}: both are the value of one
 * top-level member, {@link #KEY}, and say which API produced what is inside in {@code interface}.
 */
final class WrapperJson {

    private static final String KEY = "dial_translator_reasoning_wrapper";

    private static final JsonMapper MAPPER = mapper();

    private record Envelope<T>(@JsonProperty(KEY) @Nullable T wrapper) {}

    private WrapperJson() {}

    /** Strict: a number is not a text, a text is not a number, and nothing follows the value. */
    private static JsonMapper mapper() {
        JsonMapper mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        mapper.coercionConfigFor(LogicalType.Textual).setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Textual).setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Textual).setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        return mapper;
    }

    static String write(Object payload) {
        try {
            return MAPPER.writeValueAsString(new Envelope<>(payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot write a reasoning wrapper", e);
        }
    }

    /** Empty for what is not JSON of the shape, the JSON {@code null} and a {@code null} wrapper included. */
    static <T> Optional<T> read(String json, Class<T> payload) {
        var envelope = MAPPER.getTypeFactory().constructParametricType(Envelope.class, payload);
        try {
            Envelope<T> read = MAPPER.readValue(json, envelope);
            return read == null ? Optional.empty() : Optional.ofNullable(read.wrapper());
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }
}
