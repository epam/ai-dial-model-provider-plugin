package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.Secret;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import java.net.URI;
import java.util.Locale;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * What the openai plugin reads of a request to tell upstreams apart, and to call one.
 *
 * @param endpoint the whole URL DIAL Core means to call: the base URL of the upstream and the path of the API
 * @param host     of the endpoint, in lower case
 * @param path     of the endpoint, as it is written
 * @param headers  the request headers the extra data says to send on, which win over the credentials the vendor adds
 * @param key      X-Upstream-Key; null for none
 */
record UpstreamAddress(
        String endpoint, String host, String path, UpstreamExtraData extra, MultiMap headers, @Nullable Secret key) {

    /**
     * @throws UpstreamRefusedException when there is no endpoint, or it is no URL, or the extra data is refused
     */
    static UpstreamAddress of(AdapterRequest request) {
        var extra = UpstreamExtraData.of(request.headers());
        String endpoint = request.endpoint();
        if (endpoint == null) {
            throw UpstreamRefusedException.missingEndpoint();
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            throw UpstreamRefusedException.invalidEndpointFormat();
        }
        String host = hostOf(uri);
        if (host == null || uri.getRawPath() == null) {
            throw UpstreamRefusedException.invalidEndpointFormat();
        }
        return new UpstreamAddress(
                endpoint,
                host.toLowerCase(Locale.ROOT),
                uri.getRawPath(),
                extra,
                extra.proxied(request.headers()),
                Secret.of(request.key()));
    }

    /** A host name Java's URI does not take for one (an underscore, as a Docker service has) is still the host's. */
    private static @Nullable String hostOf(URI uri) {
        if (uri.getHost() != null) {
            return uri.getHost();
        }
        String authority = uri.getRawAuthority();
        if (authority == null) {
            return null;
        }
        String host = authority.substring(authority.lastIndexOf('@') + 1);
        int colon = host.lastIndexOf(':');
        host = colon < 0 || host.endsWith("]") ? host : host.substring(0, colon);
        return host.isEmpty() ? null : host;
    }

    /** The header a proxied Authorization carries wins over any credential, as it does for the Responses API. */
    Authorizer bearer(String credential) {
        return headers.contains("Authorization") ? Authorizer.NONE : Authorizer.bearer(credential);
    }

    Future<Authorizer> bearerKey(Secret key) {
        return credential(key, this::bearer);
    }

    Future<Authorizer> headerKey(String header, Secret key) {
        return credential(key, value -> Authorizer.header(header, new Secret(value)));
    }

    /** An empty key is a key, which no upstream takes. */
    private static Future<Authorizer> credential(Secret key, Function<String, Authorizer> authorizer) {
        return key.value().isEmpty()
                ? Future.failedFuture(UpstreamRefusedException.misconfigured(UpstreamAuth.MISSING_CREDENTIALS))
                : Future.succeededFuture(authorizer.apply(key.value()));
    }
}
