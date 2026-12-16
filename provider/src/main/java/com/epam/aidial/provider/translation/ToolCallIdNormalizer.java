package com.epam.aidial.provider.translation;

import com.google.common.hash.Hashing;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Fits the id of a tool call into the most restrictive pattern any of the APIs allows, so that the same id works for
 * every one of them, whichever the call is sent to. The Messages API takes {@code ^[a-zA-Z0-9_-]+$} and documents no
 * length limit; the Responses API allows any {@code call_id}. The pattern here is that of the Messages API with a
 * length cap of 64, a conservative limit of our own. An id that does not conform is replaced by an alias made of its
 * characters and a digest, the same for a call and for its output, so that the two agree without state.
 */
final class ToolCallIdNormalizer {

    private static final Pattern CONFORMING = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");
    private static final Pattern DISALLOWED = Pattern.compile("[^a-zA-Z0-9_-]");
    private static final int DIGEST_LENGTH = 8;
    private static final int HEAD_LENGTH = 64 - DIGEST_LENGTH - 1;

    private ToolCallIdNormalizer() {}

    static String normalize(String callId) {
        if (CONFORMING.matcher(callId).matches()) {
            return callId;
        }
        String digest = Hashing.sha256()
                .hashString(callId, StandardCharsets.UTF_8)
                .toString()
                .substring(0, DIGEST_LENGTH);
        String head = DISALLOWED.matcher(callId).replaceAll("_");
        return head.substring(0, Math.min(head.length(), HEAD_LENGTH)) + "_" + digest;
    }
}
