package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.InvalidRequestException;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.openai.core.JsonField;
import com.openai.core.JsonValue;
import com.openai.core.ObjectMappers;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.ChatModel;
import com.openai.models.ResponsesModel;
import com.openai.models.responses.EasyInputMessage;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.ResponseInputItem;
import com.openai.models.responses.ResponseStreamEvent;
import java.io.IOException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The OpenAI SDK's models behind one small door, as {@link MessagesJson} is the Anthropic SDK's. What the upstream
 * answers is read here; a body that is not JSON is an {@link UpstreamResponseException}. As there, parsing is lazy, and
 * a getter that finds a field missing or mistyped throws {@code OpenAIInvalidDataException}.
 */
public final class ResponsesJson {

    private static final JsonMapper MAPPER = ObjectMappers.jsonMapper();
    private static final ObjectReader REQUEST = SdkJson.reader(MAPPER, ResponseCreateParams.Body.class);
    private static final ObjectReader RESPONSE = SdkJson.reader(MAPPER, Response.class);
    private static final ObjectReader RESPONSE_EVENT = SdkJson.reader(MAPPER, ResponseStreamEvent.class);

    private ResponsesJson() {}

    public static ResponseCreateParams.Body parseRequest(byte[] json) {
        return SdkJson.parseRequest(REQUEST, json);
    }

    public static Response parseResponse(byte[] json) {
        return SdkJson.parseResponse(RESPONSE, json);
    }

    public static ResponseStreamEvent parseEvent(String json) {
        return SdkJson.parseEvent(RESPONSE_EVENT, json);
    }

    @SuppressWarnings("deprecation")
    public static boolean getStream(ResponseCreateParams.Body request) {
        JsonValue stream = request._additionalProperties().get("stream");
        if (stream == null || field(stream).isNull()) {
            return false;
        }
        return field(stream).asBoolean().orElseThrow(() -> new InvalidRequestException("stream: must be a boolean"));
    }

    /** A model of the SDK as another of its models, where the two have the same JSON. */
    public static <T> T convert(Object model, Class<T> type) {
        return SdkJson.convert(MAPPER, model, type);
    }

    public static String getType(@Nullable JsonValue json) {
        return Optional.ofNullable(json)
                .flatMap(value -> field(value).asObject())
                .flatMap(object -> Optional.ofNullable(object.get("type")))
                .flatMap(type -> field(type).asString())
                .orElse("(none)");
    }

    /** An input item without a {@code type} but with a {@code role}: the SDK's union does not classify it. */
    public static Optional<EasyInputMessage> typelessMessage(ResponseInputItem item) {
        try {
            return Optional.ofNullable(MAPPER.readValue(toString(item), EasyInputMessage.class))
                    .filter(message -> !message._role().isMissing())
                    .filter(message -> message._type().isMissing());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * The model as sent, whether or not the SDK knows it as one of its constants: empty if absent.
     *
     * @throws InvalidRequestException if it is not a string
     */
    public static Optional<String> getModel(ResponseCreateParams.Body request) {
        try {
            return request.model().map(model -> modelName(model)
                    .orElseThrow(() -> new InvalidRequestException("model: must be a string")));
        } catch (OpenAIInvalidDataException e) {
            throw new InvalidRequestException("model: must be a string");
        }
    }

    private static Optional<String> modelName(ResponsesModel model) {
        return model.string().or(() -> model.chat().map(ChatModel::asString));
    }

    /** The string a value holds; empty for any other value, and for none. */
    public static Optional<String> string(@Nullable JsonValue value) {
        return Optional.ofNullable(value).flatMap(v -> field(v).asString());
    }

    /** {@link JsonValue} extends the raw {@code JsonField}: through this its accessors keep their types. */
    private static JsonField<?> field(JsonValue value) {
        return value;
    }

    /**
     * The request's JSON, with {@code stream}, which the model does not have as a field, set as an additional property.
     */
    public static String requestJson(ResponseCreateParams.Builder request, boolean stream) {
        request.putAdditionalBodyProperty("stream", JsonValue.from(stream));
        return toString(request.build()._body());
    }

    public static String toString(Object model) {
        return SdkJson.toString(MAPPER, model);
    }

    /** A model of this SDK from JSON, where free-form members, such as a JSON schema, have no type of their own. */
    public static <T> T fromJson(String json, Class<T> type) {
        return SdkJson.read(MAPPER, json, type);
    }
}
