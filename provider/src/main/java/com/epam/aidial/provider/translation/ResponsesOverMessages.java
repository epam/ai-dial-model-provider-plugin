package com.epam.aidial.provider.translation;

import com.anthropic.errors.AnthropicInvalidDataException;
import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.CacheHeaders;
import com.epam.aidial.provider.api.CacheHeaders.ResponsesCacheHeaders;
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
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.inputtokens.InputTokenCountResponse;
import io.vertx.core.Future;
import io.vertx.core.http.HttpMethod;
import java.time.Clock;
import java.util.List;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenAI Responses API of a model that only speaks the Anthropic Messages API: the request is translated, sent to
 * the {@link Handler}, and what comes back is translated into the answer of the Responses API. Everything the client
 * sees is OpenAI-shaped, errors included. The mirror of {@link MessagesOverResponses}.
 *
 * <p>Nothing is stored, so a response cannot be retrieved, deleted or cancelled (a 404), and a request that
 * continues one ({@code previous_response_id}) is a 400. A request that cannot be translated is a 400; an answer of
 * the upstream that is not what the Messages API says is a 500 whose detail is logged, never sent.
 */
public final class ResponsesOverMessages implements Handler {

    private static final Logger log = LoggerFactory.getLogger(ResponsesOverMessages.class);

    private static final List<String> BASES = List.of("/openai/v1/responses", "/openai/responses");
    private static final String INPUT_TOKENS = "/input_tokens";
    private static final String CANCEL = "/cancel";
    private static final String MESSAGES_PATH = "/anthropic/v1/messages";
    private static final String COUNT_TOKENS_PATH = "/anthropic/v1/messages/count_tokens";
    private static final InterfaceType UPSTREAM = InterfaceType.ANTHROPIC_MESSAGES;
    /** A request that is only counted needs no limit: one that leaves room for any thinking budget. */
    private static final OptionalInt COUNT_MAX_TOKENS = OptionalInt.of(64_000);

    private final Handler upstream;
    private final Clock clock;
    private final OptionalInt defaultMaxTokens;

    /**
     * Whether the upstream is DIAL Core, which routes the Messages API by the model: the call then names the
     * deployment, where an upstream of its own gets the model of the client's request.
     */
    private final boolean callsCore;

    /** Served by an upstream of its own (the Messages route of the same mount): it gets the client's model. */
    public static ResponsesOverMessages withOwnUpstream(Handler upstream, Clock clock) {
        return new ResponsesOverMessages(upstream, clock, OptionalInt.empty(), false);
    }

    /**
     * Served through DIAL Core, which routes the Messages API by the model: the call names the deployment.
     *
     * @param upstream {@link CoreHandler#handle}
     * @param defaultMaxTokens the {@code max_tokens} of a request that sets no {@code max_output_tokens}, if the
     *     translator is configured with one
     */
    public static ResponsesOverMessages withCoreUpstream(Handler upstream, Clock clock, OptionalInt defaultMaxTokens) {
        return new ResponsesOverMessages(upstream, clock, defaultMaxTokens, true);
    }

    private ResponsesOverMessages(Handler upstream, Clock clock, OptionalInt defaultMaxTokens, boolean callsCore) {
        this.upstream = upstream;
        this.clock = clock;
        this.defaultMaxTokens = defaultMaxTokens;
        this.callsCore = callsCore;
    }

    @Override
    public Future<AdapterResponse> handle(AdapterRequest request) {
        String path = request.path();
        for (var base : BASES) {
            if (path.equals(base)) {
                return request.method() == HttpMethod.POST ? create(request) : notSupported();
            }
            if (path.equals(base + INPUT_TOKENS)) {
                return request.method() == HttpMethod.POST && !callsCore ? countTokens(request) : notSupported();
            }
            if (path.startsWith(base + "/")) {
                return byId(request, path.substring(base.length() + 1));
            }
        }
        return notSupported();
    }

    /** The item operations of a response: nothing is stored, so there is none. */
    private static Future<AdapterResponse> byId(AdapterRequest request, String rest) {
        String id = rest.endsWith(CANCEL) ? rest.substring(0, rest.length() - CANCEL.length()) : rest;
        boolean item = !id.contains("/") && (rest.equals(id) || request.method() == HttpMethod.POST);
        if (!item) {
            return notSupported();
        }
        return Future.succeededFuture(
                ErrorCodes.openAiError(404, "Response with id '" + id + "' not found: the translator keeps no state"));
    }

    private static Future<AdapterResponse> notSupported() {
        return Future.succeededFuture(ErrorCodes.openAiError(404, "Endpoint not supported"));
    }

    private Future<AdapterResponse> create(AdapterRequest request) {
        MessagesRequest.Translation translated;
        boolean streaming;
        var deployment = request.headers().get(MessagesOverResponses.DEPLOYMENT_HEADER);
        try {
            ResponseCreateParams.Body body = ResponsesJson.parseRequest(Buffers.array(request.body()));
            streaming = ResponsesJson.getStream(body);
            String model = callsCore && deployment != null && !deployment.isEmpty() ? deployment : requestModel(body);
            translated = MessagesRequest.translate(
                    body, model, deployment, defaultMaxTokens, CacheHeaders.asked(request.headers()));
        } catch (InvalidRequestException | OpenAIInvalidDataException e) {
            return Future.succeededFuture(ErrorCodes.openAiError(400, e.getMessage()));
        }
        if (deployment == null || deployment.isEmpty()) {
            // DIAL Core always sends it: a bug of the caller, not of the client's request
            log.error("The request has no {} header", MessagesOverResponses.DEPLOYMENT_HEADER);
            return Future.succeededFuture(internalError());
        }
        if (callsCore) {
            translated.request().model(deployment);
        }
        var cacheHeaders = translated.cacheHeaders();
        var call = TranslatorCalls.upstreamRequest(
                request,
                MESSAGES_PATH,
                MessagesJson.requestJson(translated.request(), streaming),
                cacheHeaders::toUpstream);
        return Answers.call(upstream, call)
                .compose(answer -> streaming && UpstreamClient.UpstreamResponse.isSuccess(answer.status())
                        ? Future.succeededFuture(answer)
                        : Bodies.whole(answer))
                .map(answer -> streaming
                        ? stream(answer, deployment, translated, cacheHeaders)
                        : answer(answer, deployment, translated, cacheHeaders))
                .recover(ClientGoneException.unlessGone(request.aborted(), ResponsesOverMessages::failed));
    }

    /** {@code input_tokens}, which the Messages API counts as {@code count_tokens}: the request less its limits. */
    private Future<AdapterResponse> countTokens(AdapterRequest request) {
        String json;
        try {
            ResponseCreateParams.Body body = ResponsesJson.parseRequest(Buffers.array(request.body()));
            String model = requestModel(body);
            var deployment = request.headers().get(MessagesOverResponses.DEPLOYMENT_HEADER);
            var translated = MessagesRequest.translate(body, model, deployment, COUNT_MAX_TOKENS, false);
            json = MessagesJson.countTokensJson(translated.request());
        } catch (InvalidRequestException | OpenAIInvalidDataException e) {
            return Future.succeededFuture(ErrorCodes.openAiError(400, e.getMessage()));
        }
        var call = TranslatorCalls.upstreamRequest(request, COUNT_TOKENS_PATH, json);
        return Answers.call(upstream, call)
                .compose(Bodies::whole)
                .map(answer -> tokens(answer))
                .recover(ClientGoneException.unlessGone(request.aborted(), ResponsesOverMessages::failed));
    }

    private static AdapterResponse tokens(AdapterResponse answer) {
        try {
            var failure = TranslatorCalls.relayedFailure(answer, UPSTREAM);
            if (failure.isPresent()) {
                return failure.get();
            }
            byte[] body = TranslatorCalls.bytes(answer, UPSTREAM);
            var count = InputTokenCountResponse.builder()
                    .inputTokens(MessagesJson.parseTokensCount(body))
                    .build();
            var result = AdapterResponse.json(200, ResponsesJson.toString(count));
            TranslatorHeaders.toClient(answer.headers(), result.headers());
            return result;
        } catch (UpstreamResponseException | AnthropicInvalidDataException e) {
            log.error("The Messages API answered what is not a token count: {}", e.getMessage());
            return internalError();
        } catch (RuntimeException e) {
            log.error("The Messages API token count could not be translated", e);
            return internalError();
        }
    }

    private static String requestModel(ResponseCreateParams.Body body) {
        return ResponsesJson.getModel(body).orElseThrow(() -> new InvalidRequestException("model: Field required"));
    }

    private static Future<AdapterResponse> failed(Throwable e) {
        log.error("The Messages API call failed", e);
        return Future.succeededFuture(internalError());
    }

    private AdapterResponse answer(
            AdapterResponse answer,
            String deployment,
            MessagesRequest.Translation translated,
            ResponsesCacheHeaders cacheHeaders) {
        try {
            var failure = TranslatorCalls.relayedFailure(answer, UPSTREAM);
            if (failure.isPresent()) {
                return failure.get();
            }
            byte[] body = TranslatorCalls.bytes(answer, UPSTREAM);
            var response = ResponsesAnswer.response(
                    MessagesJson.parseResponse(body), deployment, translated.echo(), translated.names(), clock);
            var result = AdapterResponse.json(200, ResponsesJson.toString(response));
            TranslatorHeaders.toClient(answer.headers(), result.headers());
            cacheHeaders.toClient(answer.headers(), result.headers());
            return result;
        } catch (UpstreamResponseException | AnthropicInvalidDataException e) {
            log.error("The Messages API answered what is not a Messages API message: {}", e.getMessage());
            return internalError();
        } catch (RuntimeException e) {
            log.error("The Messages API answer could not be translated", e);
            return internalError();
        }
    }

    private AdapterResponse stream(
            AdapterResponse answer,
            String deployment,
            MessagesRequest.Translation translated,
            ResponsesCacheHeaders cacheHeaders) {
        var failure = TranslatorCalls.relayedFailure(answer, UPSTREAM);
        if (failure.isPresent()) {
            return failure.get();
        }
        var translator = new ResponsesEventStream(deployment, translated.echo(), translated.names(), clock);
        return TranslatorCalls.stream(answer, UPSTREAM, translator, cacheHeaders::toClient);
    }

    private static AdapterResponse internalError() {
        return ErrorCodes.openAiError(500, AdapterErrors.INTERNAL_ERROR);
    }
}
