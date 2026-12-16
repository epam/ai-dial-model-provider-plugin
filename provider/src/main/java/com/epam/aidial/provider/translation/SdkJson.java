package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.InvalidRequestException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;

/** What {@link MessagesJson} and {@link ResponsesJson} share: the models of both SDKs are Jackson's. */
final class SdkJson {

    private static final String NOT_AN_OBJECT = "The request body is not valid JSON: a JSON object is expected";

    private SdkJson() {}

    static String describe(IOException e) {
        return e instanceof JsonProcessingException p ? p.getOriginalMessage() : String.valueOf(e.getMessage());
    }

    /** Data after the value is an error, as the mapper alone does not take it. */
    static ObjectReader reader(JsonMapper mapper, Class<?> type) {
        return mapper.readerFor(type).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /**
     * The request body as a model of an SDK. A body that is not a JSON object is refused without naming the model's
     * class, which is not the client's business.
     *
     * @throws InvalidRequestException for a body that is not valid JSON, or not an object
     */
    static <T> T parseRequest(ObjectReader reader, byte[] json) {
        try {
            T body = reader.readValue(json);
            if (body == null) {
                throw new InvalidRequestException(NOT_AN_OBJECT);
            }
            return body;
        } catch (MismatchedInputException e) {
            throw new InvalidRequestException(NOT_AN_OBJECT);
        } catch (IOException e) {
            throw new InvalidRequestException("The request body is not valid JSON: " + describe(e));
        }
    }

    /** What the upstream answered, as a model of an SDK. */
    static <T> T parseResponse(ObjectReader reader, byte[] json) {
        try {
            return reader.readValue(json);
        } catch (IOException e) {
            throw unreadable("a response", e);
        }
    }

    /** An event of what the upstream streams, as a model of an SDK. */
    static <T> T parseEvent(ObjectReader reader, String json) {
        try {
            return reader.readValue(json);
        } catch (IOException e) {
            throw unreadable("a stream event", e);
        }
    }

    /** A model of an SDK as JSON, in the order and spelling its API uses. */
    static String toString(JsonMapper mapper, Object model) {
        try {
            return mapper.writeValueAsString(model);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot write " + model.getClass().getSimpleName(), e);
        }
    }

    static <T> T read(JsonMapper mapper, String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + type.getSimpleName() + " from " + json, e);
        }
    }

    /** A model of an SDK as another of its models, where the two have the same JSON. */
    static <T> T convert(JsonMapper mapper, Object model, Class<T> type) {
        return read(mapper, toString(mapper, model), type);
    }

    static UpstreamResponseException unreadable(String what, IOException e) {
        return new UpstreamResponseException("not " + what + ": " + describe(e), e);
    }
}
