package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Handler;
import io.vertx.core.Future;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The routes of a mount whose upstream may speak another API than the client calls: the API of the client's path and
 * the API of the upstream decide, per request, who serves it. The same API is served by the routes as they are, the
 * other one by a translator. A path of neither API is left to the Messages routes, which answer it with a 404.
 */
public final class ApiDispatch implements Handler {

    private static final Handler UNREACHABLE =
            request -> Future.failedFuture(new IllegalStateException("The upstream of the mount has no such API"));

    private final Function<AdapterRequest, @Nullable Api> upstreamApi;
    private final Handler messages;
    private final Handler responses;
    private final Handler messagesOverResponses;
    private final Handler responsesOverMessages;

    /** The upstream of each request names its API in its endpoint (see {@link Api#ofEndpoint}). */
    public static ApiDispatch byEndpoint(
            Handler messages, Handler responses, Handler messagesOverResponses, Handler responsesOverMessages) {
        return new ApiDispatch(Api::ofEndpoint, messages, responses, messagesOverResponses, responsesOverMessages);
    }

    /** The upstream of the mount is always the Messages API, whatever its endpoint. */
    public static ApiDispatch messagesUpstream(Handler messages, Handler responsesOverMessages) {
        return new ApiDispatch(request -> Api.MESSAGES, messages, UNREACHABLE, UNREACHABLE, responsesOverMessages);
    }

    private ApiDispatch(
            Function<AdapterRequest, @Nullable Api> upstreamApi,
            Handler messages,
            Handler responses,
            Handler messagesOverResponses,
            Handler responsesOverMessages) {
        this.upstreamApi = upstreamApi;
        this.messages = messages;
        this.responses = responses;
        this.messagesOverResponses = messagesOverResponses;
        this.responsesOverMessages = responsesOverMessages;
    }

    @Override
    public Future<AdapterResponse> handle(AdapterRequest request) {
        var upstream = upstreamApi.apply(request);
        var handler =
                switch (Api.ofPath(request)) {
                    case MESSAGES -> upstream == Api.RESPONSES ? messagesOverResponses : messages;
                    case RESPONSES -> upstream == Api.MESSAGES ? responsesOverMessages : responses;
                    case null -> messages;
                };
        return handler.handle(request);
    }
}
