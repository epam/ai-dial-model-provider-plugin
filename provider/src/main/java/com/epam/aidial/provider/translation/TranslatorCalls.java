package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.api.InterfaceType;
import com.epam.aidial.provider.core.Buffers;
import io.vertx.core.MultiMap;
import io.vertx.core.buffer.Buffer;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The call a translator makes to its upstream, and how it relays the answer, for either pair of the APIs. */
final class TranslatorCalls {

    private TranslatorCalls() {}

    static AdapterRequest upstreamRequest(AdapterRequest request, String path, String json) {
        return upstreamRequest(request, path, json, headers -> {});
    }

    /**
     * The client's request, with the translated body, to {@code path}: its headers go on, the {@code X-Upstream-*}
     * ones select the upstream.
     *
     * @param cacheHeaders puts the cache affinity headers, in the coordinates of the translated body, on the headers
     */
    static AdapterRequest upstreamRequest(
            AdapterRequest request, String path, String json, Consumer<MultiMap> cacheHeaders) {
        var headers = TranslatorHeaders.toUpstream(request.headers());
        cacheHeaders.accept(headers);
        return new AdapterRequest(
                request.method(),
                path,
                request.query(),
                headers,
                Buffer.buffer(json),
                request.aborted(),
                request.core());
    }

    /**
     * The answer of the upstream to a request that is not streamed.
     *
     * @param upstream the API the translator calls
     */
    static byte[] bytes(AdapterResponse answer, InterfaceType upstream) {
        if (answer.body() instanceof Body.Bytes bytes) {
            return Buffers.array(bytes.buffer());
        }
        // a whole answer was asked for
        throw new IllegalStateException(
                "The " + upstream.apiName() + " answered a stream for a request that is not streamed");
    }

    /**
     * The upstream's failure, if the answer is one: with the same status, its message and its headers (a {@code
     * Retry-After}, say), in the shape of the other API, the one the client speaks.
     *
     * @param upstream the API the translator calls
     */
    static Optional<AdapterResponse> relayedFailure(AdapterResponse answer, InterfaceType upstream) {
        var status = answer.status();
        if (status < 400) {
            return Optional.empty();
        }
        var body = bytes(answer, upstream);
        var message = ErrorBodies.message(body, "The " + upstream.apiName() + " handler answered " + status);
        var error =
                switch (upstream) {
                    case ANTHROPIC_MESSAGES -> ErrorCodes.openAiError(status, message);
                    case OPENAI_RESPONSES -> ErrorCodes.anthropicError(status, ErrorBodies.code(body), message);
                };
        TranslatorHeaders.toClient(answer.headers(), error.headers());
        return Optional.of(error);
    }

    /**
     * The upstream's event stream, translated, as the answer; a failure is relayed whole.
     *
     * @param upstream the API the translator calls
     * @param translator what translates its events, made only when there is a stream to translate
     * @param cacheHeaders puts the cache affinity headers on the client's, from the upstream's
     */
    static AdapterResponse stream(
            AdapterResponse answer,
            InterfaceType upstream,
            EventTranslator translator,
            BiConsumer<MultiMap, MultiMap> cacheHeaders) {
        var translated = new TranslatedStream(translator);
        switch (answer.body()) {
            case Body.Stream stream ->
                stream.pipe().endOnFailure(false).to(translated.sink()).onFailure(translated::fail);
            case Body.Bytes whole -> {
                translated.sink().write(whole.buffer());
                translated.sink().end();
            }
        }
        var result = new AdapterResponse(
                answer.status(),
                MultiMap.caseInsensitiveMultiMap().set("Content-Type", "text/event-stream; charset=utf-8"),
                new Body.Stream(translated.output().pipe()));
        TranslatorHeaders.toClient(answer.headers(), result.headers());
        cacheHeaders.accept(answer.headers(), result.headers());
        return result;
    }
}
