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
        String rawPath = uri.getRawPath();
        if (host == null || rawPath == null) {
            throw UpstreamRefusedException.invalidEndpointFormat();
        }
        return new EndpointUrl(host.toLowerCase(Locale.ROOT), rawPath);
    }

    /**
     * A host name Java's URI does not take for one (an underscore, as a Docker service has) is still the host's: it is
     * what the authority holds without the user info and the port.
     *
     * <pre>
     * scheme://[userinfo@]host[:port]/path -> host
     * http://gemini_proxy:8000/path        -> gemini_proxy
     * http://[2001:db8::1]:8080/path       -> [2001:db8::1]
     * </pre>
     */
    private static @Nullable String hostOf(URI uri) {
        if (uri.getHost() instanceof String host) {
            return host;
        }
        String authority = uri.getRawAuthority();
        if (authority == null) {
            return null;
        }
        String hostAndPort = authority.substring(authority.lastIndexOf('@') + 1);
        int colon = hostAndPort.lastIndexOf(':');
        String host = colon < 0 || hostAndPort.endsWith("]") ? hostAndPort : hostAndPort.substring(0, colon);
        return host.isEmpty() ? null : host;
    }
}
