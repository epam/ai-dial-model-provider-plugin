package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.function.Supplier;

/**
 * The members of {@code X-Upstream-Extra-Data} that an upstream reads. An absent or empty header gives no members; a
 * header that is not a JSON object, or has a member of another type than the upstream reads, is an {@link
 * UpstreamRefusedException}.
 */
public final class ExtraData {

    private ExtraData() {}

    public static <T> T read(AdapterRequest request, Class<T> type, Supplier<T> none) {
        String raw = request.headers().get(AdapterRequest.EXTRA_DATA_HEADER);
        if (raw == null || raw.isEmpty()) {
            return none.get();
        }
        try {
            T bound = Json.binder(type).readValue(raw);
            if (bound != null) {
                return bound;
            }
        } catch (JsonProcessingException e) {
            // answered below, with no word of the value: it may hold credentials
        }
        throw UpstreamRefusedException.misconfigured(
                AdapterRequest.EXTRA_DATA_HEADER + " is not a JSON object with the members this upstream reads");
    }
}
