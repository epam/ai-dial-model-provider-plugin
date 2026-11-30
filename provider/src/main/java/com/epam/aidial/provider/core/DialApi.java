package com.epam.aidial.provider.core;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.upstream.ClientGoneException;
import com.epam.aidial.provider.upstream.UpstreamClient;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.concurrent.ThreadLocalRandom;

public final class DialApi {

    static final String USER_INFO = "/v1/user/info";

    private static final int ATTEMPTS = 3;

    private final Vertx vertx;

    public DialApi(Vertx vertx) {
        this.vertx = vertx;
    }

    enum Retry {
        TRANSPORT,
        TRANSPORT_AND_STATUS
    }

    public static final class DownloadException extends RuntimeException {

        DownloadException(int status) {
            super("DIAL answered " + status, null, false, false);
        }

        DownloadException(Throwable cause) {
            super(cause.getMessage(), cause, false, false);
        }
    }

    public Future<Buffer> getUserInfo(RequestContext ctx, String key) {
        return request(ctx, HttpMethod.GET, USER_INFO, key, Buffer.buffer(), Retry.TRANSPORT);
    }

    Future<Buffer> request(RequestContext ctx, HttpMethod method, String path, String key, Buffer body, Retry retry) {
        return attempt(ctx, method, path, key, body, retry, 1).compose(answer -> switch (answer) {
            case Answer.Response r ->
                UpstreamClient.UpstreamResponse.isSuccess(r.status())
                        ? Future.succeededFuture(r.body())
                        : Future.<Buffer>failedFuture(new DownloadException(r.status()));
            case Answer.Failed f -> Future.<Buffer>failedFuture(new DownloadException(f.error()));
        });
    }

    private Future<Answer> attempt(
            RequestContext ctx, HttpMethod method, String path, String key, Buffer body, Retry retry, int n) {
        MultiMap headers = MultiMap.caseInsensitiveMultiMap().set("Api-Key", key);
        Future<Void> aborted = ctx.aborted();
        AdapterRequest request = new AdapterRequest(method, path, null, headers, body, aborted, ctx.core());
        return Answers.call(ctx.core(), request)
                .compose(Bodies::whole)
                .map(response -> (Answer) new Answer.Response(response.status(), bodyOf(response)))
                .recover(e -> Future.succeededFuture(new Answer.Failed(e)))
                .compose(answer -> {
                    Throwable error = answer instanceof Answer.Failed f ? f.error() : null;
                    if (ClientGoneException.isGone(error, aborted)) {
                        return Future.failedFuture(new ClientGoneException());
                    }
                    if (!retried(answer, retry) || n == ATTEMPTS) {
                        return Future.succeededFuture(answer);
                    }
                    Promise<Answer> next = Promise.promise();
                    vertx.setTimer(backoffMillis(n), t -> attempt(ctx, method, path, key, body, retry, n + 1)
                            .onComplete(next));
                    return next.future();
                });
    }

    private static Buffer bodyOf(AdapterResponse response) {
        return ((Body.Bytes) response.body()).buffer();
    }

    private static boolean retried(Answer answer, Retry retry) {
        if (answer instanceof Answer.Response r) {
            return retry == Retry.TRANSPORT_AND_STATUS && (r.status() == 408 || r.status() == 409 || r.status() == 429);
        }
        return true;
    }

    private static long backoffMillis(int n) {
        /** 0.5 s * 2^n, jittered by up to 0.5 s either way, at least 1 ms. */
        long millis =
                (long) (((1 << n) / 2.0 - 0.5 + ThreadLocalRandom.current().nextDouble()) * 1000);
        return Math.max(1, millis);
    }

    private sealed interface Answer {

        record Response(int status, Buffer body) implements Answer {}

        record Failed(Throwable error) implements Answer {}
    }
}
