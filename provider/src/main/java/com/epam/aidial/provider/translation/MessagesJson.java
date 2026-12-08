package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonField;
import com.anthropic.core.JsonMissing;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaMessageTokensCount;
import com.anthropic.models.beta.messages.MessageCountTokensParams;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

public final class MessagesJson {

    private static final JsonMapper MAPPER = ObjectMappers.jsonMapper();
    private static final ObjectReader REQUEST = SdkJson.reader(MAPPER, MessageCreateParams.Body.class);
    private static final ObjectReader RESPONSE = SdkJson.reader(MAPPER, Message.class);
    private static final ObjectReader RESPONSE_EVENT = SdkJson.reader(MAPPER, RawMessageStreamEvent.class);

    private MessagesJson() {}

    public static MessageCreateParams.Body parseRequest(byte[] json) {
        return SdkJson.parseRequest(REQUEST, json);
    }

    public static Message parseResponse(byte[] json) {
        return SdkJson.parseResponse(RESPONSE, json);
    }

    public static RawMessageStreamEvent parseEvent(String json) {
        return SdkJson.parseEvent(RESPONSE_EVENT, json);
    }

    public static String requestJson(MessageCreateParams.Builder request, boolean stream) {
        request.putAdditionalBodyProperty("stream", JsonValue.from(stream));
        return toString(request.build()._body());
    }

    @SuppressWarnings("unchecked")
    public static String countTokensJson(MessageCreateParams.Builder request) {
        var count = convert(request.build()._body(), MessageCountTokensParams.Body.class);
        return toString(count.toBuilder()
                .cacheControl(JsonMissing.of())
                .additionalProperties(Map.of())
                .build());
    }

    /** What {@code count_tokens} answers. */
    public static long parseTokensCount(byte[] json) {
        try {
            return MAPPER.readValue(json, BetaMessageTokensCount.class).inputTokens();
        } catch (IOException e) {
            throw SdkJson.unreadable("a message tokens count", e);
        }
    }

    public static String getWebSearchQuery(JsonValue input) {
        return field(input)
                .asObject()
                .flatMap(object -> Optional.ofNullable(object.get("query")))
                .flatMap(query -> field(query).asString())
                .orElse("");
    }

    public static <T> T convert(Object model, Class<T> type) {
        return SdkJson.convert(MAPPER, model, type);
    }

    public static String getType(JsonValue json) {
        return field(json)
                .asObject()
                .flatMap(object -> Optional.ofNullable(object.get("type")))
                .flatMap(type -> field(type).asString())
                .orElse("(none)");
    }

    /** {@code stream} is not a field of the model: it is one of its additional properties. */
    public static boolean getStream(MessageCreateParams.Body request) {
        return optional(additional(request, "stream"), JsonField::asBoolean, "stream: must be a boolean")
                .orElse(false);
    }

    /**
     * A number of the request the model has no field for (the sampling parameters {@code temperature} and {@code
     * top_p} are not in it), as sent; empty if absent or null.
     *
     * @throws InvalidRequestException if it is not a number
     */
    public static Optional<Number> getNumber(MessageCreateParams.Body request, String name) {
        return optional(additional(request, name), JsonField::asNumber, name + ": must be a number");
    }

    /**
     * An optional field of a known type: empty if absent or null.
     *
     * @throws InvalidRequestException if it is of another type
     */
    public static <T> Optional<T> optional(JsonField<T> field, String name) {
        return optional(field, JsonField::asKnown, name + ": has the wrong type");
    }

    private static <F, T> Optional<T> optional(
            JsonField<F> field, Function<JsonField<F>, Optional<T>> read, String error) {
        if (field.isMissing() || field.isNull()) {
            return Optional.empty();
        }
        return Optional.of(read.apply(field).orElseThrow(() -> new InvalidRequestException(error)));
    }

    /**
     * The model as sent, whatever it is called: empty if absent or null.
     *
     * @throws InvalidRequestException if it is not a string
     */
    public static Optional<String> getModel(MessageCreateParams.Body request) {
        return optional(
                request._model(),
                model -> model.asKnown().flatMap(m -> m._value().asString()),
                "model: has the wrong type");
    }

    private static JsonField<?> additional(MessageCreateParams.Body request, String name) {
        return field(request._additionalProperties().getOrDefault(name, JsonMissing.of()));
    }

    /**
     * The name of a union's {@code type}, as sent: of a variant the SDK has no constant for too. A union's own {@code
     * type()} reads it from the raw value; {@code (none)} if there is none.
     */
    public static String typeName(JsonField<String> type) {
        return type.asString().orElse("(none)");
    }

    /** The string a constant of the model holds, such as the {@code media_type} of a PDF. */
    public static Optional<String> string(JsonValue value) {
        return field(value).asString();
    }

    public static Optional<JsonValue> object(String json) {
        try {
            var value = MAPPER.readValue(json, JsonValue.class);
            return field(value).asObject().isPresent() ? Optional.of(value) : Optional.empty();
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    /** {@link JsonValue} extends the raw {@code JsonField}: through this its accessors keep their types. */
    private static JsonField<?> field(JsonValue value) {
        return value;
    }

    public static String toString(Object model) {
        return SdkJson.toString(MAPPER, model);
    }
}
