package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.api.CacheHeaders;
import com.epam.aidial.provider.core.Answers;
import io.vertx.core.MultiMap;
import java.util.Locale;

/** The headers of the call a translator makes, and of the answer it gives: the body of neither is the one relayed. */
final class TranslatorHeaders {

    private TranslatorHeaders() {}

    /**
     * The client's headers go on, but for those that describe another body than the translated one, which is read
     * whole, so it must come as plain bytes.
     */
    static MultiMap toUpstream(MultiMap client) {
        return MultiMap.caseInsensitiveMultiMap()
                .addAll(client)
                .remove("Content-Length")
                .remove("Accept-Encoding")
                .set("Content-Type", "application/json");
    }

    /** Those of the upstream that describe its body, or the cache of its coordinates, are not the client's. */
    static void toClient(MultiMap upstream, MultiMap client) {
        var forwarded = MultiMap.caseInsensitiveMultiMap();
        upstream.forEach(header -> {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            if (!name.startsWith("content-") && !CacheHeaders.isCacheHeader(name)) {
                forwarded.add(header.getKey(), header.getValue());
            }
        });
        Answers.copyForwarded(forwarded, client);
    }
}
