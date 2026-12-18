package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.api.CacheBreakpoint;
import com.epam.aidial.provider.api.CacheHeaders;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.epam.aidial.provider.core.Buffers;
import com.epam.aidial.provider.core.Routes;
import com.epam.aidial.provider.core.Unsent;
import com.epam.aidial.provider.json.RequestBody;
import com.epam.aidial.provider.upstream.AdapterErrors;
import com.epam.aidial.provider.upstream.Failure;
import com.epam.aidial.provider.upstream.UpstreamClient;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpMethod;
import java.time.Clock;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The route of one {@link ApiDefinition}: the request goes to the upstream the plugin's vendors name, as it is, and
 * the answer comes back as it is. Whose upstream it is changes where the request goes and how it is signed, nothing
 * else.
 */
public final class DefinedApiRoutes implements Routes.Group {

    private final String prefix;
    private final ApiDefinition api;
    private final UpstreamResolver upstreams;
    private final UpstreamClient client;
    private final AdapterErrors errors;
    private final Clock clock;

    /**
     * @param prefix the mount of the plugin, for the log
     * @param errors the plugin's own wording of a failure
     */
    public DefinedApiRoutes(
            String prefix,
            ApiDefinition api,
            UpstreamResolver upstreams,
            UpstreamClient client,
            AdapterErrors errors,
            Clock clock) {
        this.prefix = prefix;
        this.api = api;
        this.upstreams = upstreams;
        this.client = client;
        this.errors = errors;
        this.clock = clock;
    }

    @Override
    public void register(Routes routes) {
        routes.add(HttpMethod.POST, api.clientPath(), this::handle);
    }

    Future<AdapterResponse> handle(AdapterRequest request) {
        String path = prefix + request.path();
        Upstream upstream;
        RequestBody body;
        try {
            upstream = upstreams.resolve(request, api);
            body = RequestBody.parse(Buffers.array(request.body()), null);
        } catch (UpstreamRefusedException | InvalidRequestException e) {
            return Failure.answer(e, path, errors);
        }
        CacheBreakpoint breakpoint =
                CacheHeaders.asked(request.headers()) ? api.caching().breakpoint(body.bytes()) : null;
        // Not the request: it holds the body, which the callbacks below must not keep alive (see Unsent).
        Future<Void> aborted = request.aborted();
        MultiMap headers = MultiMap.caseInsensitiveMultiMap();
        request.headers().forEach(header -> {
            if (api.passesHeader(header.getKey())) {
                headers.add(header.getKey(), header.getValue());
            }
        });
        upstream.headers()
                .names()
                .forEach(name -> headers.set(name, upstream.headers().getAll(name)));
        headers.set("Content-Type", "application/json").set("Accept", "application/json");
        var unsent = new Unsent(body.bytes());
        return upstream.credentials()
                .forRequest(request.context())
                .compose(authorize -> authorize
                        .authorize(HttpMethod.POST, upstream.url(), headers, unsent.peek())
                        .compose(v -> client.send(HttpMethod.POST, upstream.url(), headers, unsent.take(), aborted)))
                .compose(response -> relay(response, breakpoint))
                .recover(e -> Failure.answer(e, path, errors));
    }

    /** The answer is read whole: a cut body is a failure, not a cut 200, and the cache headers go by what it says. */
    private Future<AdapterResponse> relay(
            UpstreamClient.UpstreamResponse response, @Nullable CacheBreakpoint breakpoint) {
        MultiMap headers = MultiMap.caseInsensitiveMultiMap().addAll(response.headers());
        List.copyOf(headers.names()).stream()
                .filter(CacheHeaders::isCacheHeader)
                .forEach(headers::remove);
        headers.remove("Content-Length");
        return response.body().map(body -> {
            if (breakpoint != null && response.status() == 200 && api.caching().cached(Buffers.array(body))) {
                CacheHeaders.stamp(headers, breakpoint, clock.instant());
            }
            return new AdapterResponse(response.status(), headers, new Body.Bytes(body));
        });
    }
}
