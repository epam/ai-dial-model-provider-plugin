package com.epam.aidial.provider.translation;

import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.epam.aidial.provider.anthropic.AnthropicErrors;
import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.CacheHeaders.MessagesCacheHeaders;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.api.InterfaceType;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.epam.aidial.provider.core.Answers;
import com.epam.aidial.provider.core.Bodies;
import com.epam.aidial.provider.core.Buffers;
import com.epam.aidial.provider.upstream.AdapterErrors;
import com.epam.aidial.provider.upstream.ClientGoneException;
import com.epam.aidial.provider.upstream.UpstreamClient;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.responses.Response;
import io.vertx.core.Future;
import io.vertx.core.http.HttpMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Anthropic Messages API of a model that only speaks the OpenAI Responses API: the request is translated, sent to
 * the {@link Handler}, and what comes back is translated into the answer of the Messages API. Everything the
 * client sees is Anthropic-shaped, errors included.
 *
 * <p>A request that cannot be translated is a 400; an answer of the upstream that is not what the Responses API says
 * is a 500 whose detail is logged, never sent.
 */
public final class MessagesOverResponses implements Handler {

    private static final Logger log = LoggerFactory.getLogger(MessagesOverResponses.class);

    private static final String MESSAGES_PATH = "/anthropic/v1/messages";
    private static final String RESPONSES_PATH = "/openai/v1/responses";
    private static final InterfaceType UPSTREAM = InterfaceType.OPENAI_RESPONSES;

    /** DIAL Core names the deployment the client called: the model of the message, whatever model the request says. */
    static final String DEPLOYMENT_HEADER = "X-DIAL-DEPLOYMENT-ID";

    private final Handler upstream;

    /**
     * Whether the upstream is DIAL Core, which routes the Responses API by the model: the call then names the
     * deployment, where an upstream of its own gets the model of the client's request.
     */
    private final boolean callsCore;

    /** Served by an upstream of its own: it gets the model of the client's request. */
    public static MessagesOverResponses withOwnUpstream(Handler upstream) {
        return new MessagesOverResponses(upstream, false);
    }

    /**
     * Served through DIAL Core, which routes the Responses API by the model: the call names the deployment. {@code
     * upstream} is {@link CoreHandler#handle}.
     */
    public static MessagesOverResponses withCoreUpstream(Handler upstream) {
        return new MessagesOverResponses(upstream, true);
    }

    private MessagesOverResponses(Handler upstream, boolean callsCore) {
        this.upstream = upstream;
        this.callsCore = callsCore;
    }

    @Override
    public Future<AdapterResponse> handle(AdapterRequest request) {
        if (request.method() == HttpMethod.POST && request.path().equals(MESSAGES_PATH)) {
            return create(request);
        }
        return notSupported();
    }

    private static Future<AdapterResponse> notSupported() {
        return Future.succeededFuture(AnthropicErrors.error(404, "not_found_error", "Endpoint not supported"));
    }

    private Future<AdapterResponse> create(AdapterRequest request) {
        var names = new ToolNamesNormalizer();
        ResponsesRequest.Translation translated;
        boolean streaming;
        try {
            MessageCreateParams.Body body = MessagesJson.parseRequest(Buffers.array(request.body()));
            boolean stream = MessagesJson.getStream(body);
            translated = ResponsesRequest.translate(body, names);
            streaming = stream;
        } catch (InvalidRequestException | AnthropicInvalidDataException e) {
            return Future.succeededFuture(invalidRequest(e.getMessage()));
        }
        var deployment = request.headers().get(DEPLOYMENT_HEADER);
        if (deployment == null || deployment.isEmpty()) {
            // DIAL Core always sends it: a bug of the caller, not of the client's request
            log.error("The request has no {} header", DEPLOYMENT_HEADER);
            return Future.succeededFuture(internalError());
        }
        if (callsCore) {
            translated.request().model(deployment);
        }
        var cacheHeaders = translated.cacheHeaders();
        // The path is in the Messages body's coordinates: in the Responses body's it is another one, or none
        var call = TranslatorCalls.upstreamRequest(
                request,
                RESPONSES_PATH,
                ResponsesJson.requestJson(translated.request(), streaming),
                cacheHeaders::toUpstream);
        return Answers.call(upstream, call)
                .compose(answer -> streaming && UpstreamClient.UpstreamResponse.isSuccess(answer.status())
                        ? Future.succeededFuture(answer)
                        : Bodies.whole(answer))
                .map(answer -> streaming
                        ? stream(answer, deployment, names, cacheHeaders)
                        : answer(answer, deployment, names, cacheHeaders))
                .recover(ClientGoneException.unlessGone(request.aborted(), MessagesOverResponses::failed));
    }

    private static Future<AdapterResponse> failed(Throwable e) {
        log.error("The Responses API call failed", e);
        return Future.succeededFuture(internalError());
    }

    private AdapterResponse answer(
            AdapterResponse answer, String deployment, ToolNamesNormalizer names, MessagesCacheHeaders cacheHeaders) {
        try {
            var failure = TranslatorCalls.relayedFailure(answer, UPSTREAM);
            if (failure.isPresent()) {
                return failure.get();
            }
            byte[] body = TranslatorCalls.bytes(answer, UPSTREAM);
            Response response = ResponsesJson.parseResponse(body);
            var message = AdapterResponse.json(
                    200, MessagesJson.toString(MessagesAnswer.message(response, deployment, names)));
            TranslatorHeaders.toClient(answer.headers(), message.headers());
            cacheHeaders.toClient(answer.headers(), message.headers());
            return message;
        } catch (MessagesAnswer.ResponseFailedException e) {
            return ErrorCodes.anthropicError(e.status(), e.code(), e.getMessage());
        } catch (UpstreamResponseException | OpenAIInvalidDataException e) {
            log.error("The Responses API answered what is not a Responses API response: {}", e.getMessage());
            return internalError();
        } catch (RuntimeException e) {
            log.error("The Responses API answer could not be translated", e);
            return internalError();
        }
    }

    private AdapterResponse stream(
            AdapterResponse answer, String deployment, ToolNamesNormalizer names, MessagesCacheHeaders cacheHeaders) {
        var failure = TranslatorCalls.relayedFailure(answer, UPSTREAM);
        if (failure.isPresent()) {
            return failure.get();
        }
        var translator = new MessagesEventStream(deployment, names);
        return TranslatorCalls.stream(answer, UPSTREAM, translator, cacheHeaders::toClient);
    }

    private static AdapterResponse invalidRequest(String message) {
        return AnthropicErrors.error(400, "invalid_request_error", message);
    }

    private static AdapterResponse internalError() {
        return AnthropicErrors.error(500, "api_error", AdapterErrors.INTERNAL_ERROR);
    }
}
