package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.credentials.Authorizer;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;

/**
 * Where a vendor sends a request of an API and how it signs it in.
 *
 * @param headers everything but the credentials and the content headers, which the API's routes add
 */
public record Upstream(String url, MultiMap headers, Credentials credentials) {

    @FunctionalInterface
    public interface Credentials {

        /** Fails with what the credentials' own source fails with, e.g. a token that cannot be had. */
        Future<Authorizer> forRequest(RequestContext context);
    }
}
