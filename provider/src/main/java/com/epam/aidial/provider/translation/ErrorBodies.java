package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonValue;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The message of an error body the upstream, or DIAL Core, answered: the Anthropic API's and the OpenAI API's
 * both say it as {@code error.message}; the Messages API's error event also says the {@code error.type}. Read
 * leniently: what is no error body, or has no message, has none.
 */
final class ErrorBodies {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final int MAX_LENGTH = 1024;

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Body(@JsonProperty("error") Error error) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Error(
            @JsonProperty("type") String type,
            @JsonProperty("code") String code,
            @JsonProperty("message") String message) {}

    private ErrorBodies() {}

    /** The {@code error.message}, else the body's text, else {@code fallback}; cut to 1 024 characters. */
    static String message(byte[] body, String fallback) {
        String text = new String(body, StandardCharsets.UTF_8);
        String message =
                of(text).map(Error::message).filter(m -> !m.isEmpty()).orElse(text.isBlank() ? fallback : text);
        return message.length() > MAX_LENGTH ? message.substring(0, MAX_LENGTH) + "…" : message;
    }

    /** The {@code error.code}, else empty. */
    static String code(byte[] body) {
        return of(new String(body, StandardCharsets.UTF_8)).map(Error::code).orElse("");
    }

    /** The {@code error} of an event the Messages API streams, read from the tree the SDK parsed it to. */
    static Optional<Error> of(JsonValue event) {
        try {
            return Optional.ofNullable(MessagesJson.convert(event, Body.class)).map(Body::error);
        } catch (IllegalStateException e) {
            return Optional.empty();
        }
    }

    private static Optional<Error> of(String text) {
        try {
            return Optional.ofNullable(MAPPER.readValue(text, Body.class)).map(Body::error);
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }
}
