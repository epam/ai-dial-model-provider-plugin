package com.epam.aidial.provider.upstream;

import java.net.URI;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The parts of an upstream's endpoint that tell it apart.
 *
 * @param host in lower case
 * @param path as it is written
 */
public record EndpointUrl(String host, String path) {

    /**
     * @throws UpstreamRefusedException when the endpoint is no URL of a host
     */
    public static EndpointUrl parse(String endpoint) {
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
        return new EndpointUrl(host.toLowerCase(Locale.ROOT), uri.getRawPath());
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
}
