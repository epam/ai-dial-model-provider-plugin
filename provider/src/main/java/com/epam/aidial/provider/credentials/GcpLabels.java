package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.credentials.TagFitting.Fitted;
import com.epam.aidial.provider.credentials.TagSources.EmptyKey;
import com.epam.aidial.provider.credentials.TagSources.Tagged;
import com.epam.aidial.provider.json.Json;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.Level;

/**
 * GCP_LABELS maps each label key to its value source: the request's model ("Vertex.modelId") or a path into the DIAL
 * user info ("UserInfo.&lt;path&gt;"). In this process it is always an object of strings. A failure to get a label
 * never fails the request: only the labels of that source are lost.
 */
public final class GcpLabels {

    /** The header that carries the labels of a partner model (Claude) as base64-encoded JSON. */
    public static final String HEADER = "X-Vertex-AI-Labels";

    static final String MODEL_SOURCE = "Vertex.modelId";

    // GCP's limits for the labels of partner models
    // (https://docs.cloud.google.com/vertex-ai/generative-ai/docs/multimodal/add-labels-to-api-calls).
    static final int MAX_LABELS = 32;
    static final int MAX_KEY = 63;
    static final int MAX_VALUE = 63;

    private static final String WHAT = "GCP labels";

    private static final TagFitting.Rules RULES = new TagFitting.Rules(
            WHAT,
            "whose key doesn't start with a lowercase letter",
            MAX_LABELS,
            MAX_KEY,
            key -> fitLabel(key, MAX_KEY),
            value -> fitLabel(value, MAX_VALUE),
            GcpLabels::startsWithLetter,
            // Model ids, emails and the like rarely fit the limits as they are
            Level.DEBUG);

    private final TagSources sources;

    GcpLabels(Map<String, String> entries, DialApi dial) {
        this.sources = new TagSources(entries, MODEL_SOURCE, WHAT, EmptyKey.SKIP, dial);
    }

    /** Null when GCP_LABELS labels nothing. */
    public static @Nullable GcpLabels of(Config config, DialApi dial) {
        return config.gcpLabels() == null ? null : new GcpLabels(config.gcpLabels(), dial);
    }

    public static boolean usesUserInfo(Config config) {
        return TagSources.usesUserInfo(config.gcpLabels());
    }

    /**
     * Fails only with ClientGoneException, when the client goes.
     *
     * @param model null when the request has none
     * @param headers the request's headers: the user info is that of their API key
     * @return the value of the {@link #HEADER}, null when there is no label to send
     */
    public Future<@Nullable String> header(RequestContext ctx, MultiMap headers, @Nullable String model) {
        return sources.resolve(ctx, headers, model).map(GcpLabels::encode);
    }

    static @Nullable String encode(List<Tagged> labels) {
        Map<String, String> fitted = new LinkedHashMap<>();
        for (Fitted f : TagFitting.fit(labels, RULES)) {
            fitted.put(f.key(), f.value());
        }
        if (fitted.isEmpty()) {
            return null;
        }
        return Base64.getEncoder().encodeToString(Json.encode(fitted).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * GCP allows lowercase letters, numbers, "_" and "-", international characters included: it validates the labels
     * of partner models against [\p{Ll}\p{Lo}\p{N}_-]. Any other character becomes "_", and an "@" is spelled out, so
     * that an email stays readable. Cut to max characters.
     */
    static String fitLabel(String s, int max) {
        String lower = s.toLowerCase(Locale.ROOT).replace("@", "_at_");
        return TagFitting.fitChars(lower, max, cp -> isLetter(cp) || isNumber(cp) || cp == '_' || cp == '-');
    }

    /** A key starts with a lowercase letter or an international one. */
    private static boolean startsWithLetter(String key) {
        return !key.isEmpty() && isLetter(key.codePointAt(0));
    }

    /** Unicode's Ll and Lo categories. */
    private static boolean isLetter(int cp) {
        int type = Character.getType(cp);
        return type == Character.LOWERCASE_LETTER || type == Character.OTHER_LETTER;
    }

    /** Unicode's N category. */
    private static boolean isNumber(int cp) {
        return switch (Character.getType(cp)) {
            case Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true;
            default -> false;
        };
    }
}
