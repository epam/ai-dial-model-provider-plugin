package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.openai.UpstreamExtraData;
import org.jspecify.annotations.Nullable;

public enum Api {
    /** The Anthropic Messages API. */
    MESSAGES,
    /** The OpenAI Responses API. */
    RESPONSES;

    private static final String MESSAGES_PATH = "/v1/messages";
    private static final String RESPONSES_PATH = "/responses";

    /** The API the client calls, by the path of the request. */
    public static @Nullable Api ofPath(AdapterRequest request) {
        return of(request.path());
    }

    /**
     * The API of the upstream, by the endpoint the request names (X-Upstream-Endpoint). An endpoint that says no API,
     * or none, is the Responses API when the extra data allows no endpoint: the upstream is then built from it.
     */
    public static @Nullable Api ofEndpoint(AdapterRequest request) {
        String endpoint = request.endpoint();
        Api api = endpoint == null ? null : of(endpoint);
        return api == null && UpstreamExtraData.allowsNoEndpoint(request) ? RESPONSES : api;
    }

    /**
     * {@code /v1/messages} in it is the Messages API; {@code /responses} at its end, or followed by the operations of a
     * response ({@code /input_tokens}, {@code /<id>}, {@code /<id>/cancel}), the Responses API. Null when it says
     * neither, or both: the routes are then left to serve it, or to refuse it.
     */
    private static @Nullable Api of(String address) {
        boolean messages = address.contains(MESSAGES_PATH);
        boolean responses = address.endsWith(RESPONSES_PATH) || address.contains(RESPONSES_PATH + "/");
        if (messages == responses) {
            return null;
        }
        return messages ? MESSAGES : RESPONSES;
    }
}
