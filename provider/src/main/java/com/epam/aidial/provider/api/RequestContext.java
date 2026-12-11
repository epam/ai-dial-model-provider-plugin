package com.epam.aidial.provider.api;

import io.vertx.core.Future;

public record RequestContext(Future<Void> aborted, Handler core) {}
