package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.ClientGoneException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The entries of a setting that maps each key to its value source: the request's model, named by the model source of
 * the cloud, or a path into the DIAL user info ("UserInfo.&lt;path&gt;"). AWS_SESSION_TAGS and GCP_LABELS are such
 * settings; the cloud fits the values to its own limits (see {@link TagFitting}).
 */
final class TagSources {

    static final String USER_INFO_PREFIX = "UserInfo.";

    private static final Logger log = LoggerFactory.getLogger(TagSources.class);

    // A sign and digits; ASCII digits only: an index such as "1_0" is not an integer here (README "Checks").
    private static final Pattern ARRAY_INDEX = Pattern.compile("[+-]?[0-9]+");

    /** What the request does when its api-key is empty: the DIAL client refuses an empty key. */
    enum EmptyKey {
        FAIL,
        SKIP
    }

    record Tagged(String key, String source, String value) {}

    private record UserInfoTag(String key, String source) {

        String path() {
            return source.substring(USER_INFO_PREFIX.length());
        }
    }

    private final DialApi dial;
    private final String modelSource;
    private final String what;
    private final EmptyKey onEmptyKey;
    private final List<String> modelKeys = new ArrayList<>();
    private final List<UserInfoTag> userInfoTags = new ArrayList<>();

    /**
     * An entry of an unknown source is warned of here, once, not per request.
     *
     * @param what the entries as the logs name them, e.g. "AWS STS session tags"
     */
    TagSources(Map<String, String> entries, String modelSource, String what, EmptyKey onEmptyKey, DialApi dial) {
        this.dial = dial;
        this.modelSource = modelSource;
        this.what = what;
        this.onEmptyKey = onEmptyKey;
        entries.forEach((key, source) -> {
            if (source.equals(modelSource)) {
                modelKeys.add(key);
            } else if (source.startsWith(USER_INFO_PREFIX)) {
                userInfoTags.add(new UserInfoTag(key, source));
            } else {
                log.atWarn()
                        .addKeyValue("key", key)
                        .addKeyValue("source", source)
                        .log("Skipping an entry of " + what + ": unknown value source");
            }
        });
    }

    static boolean usesUserInfo(@Nullable Map<String, String> entries) {
        return entries != null && entries.values().stream().anyMatch(source -> source.startsWith(USER_INFO_PREFIX));
    }

    /**
     * model is null when the request has none (a route without a body, or a body whose model is no string). Fails with
     * ClientGoneException when the client goes, and for an empty api-key when asked to {@link EmptyKey#FAIL}.
     *
     * @param headers the request's headers: the user info is that of their API key
     */
    Future<List<Tagged>> resolve(RequestContext ctx, MultiMap headers, @Nullable String model) {
        if (model == null && !modelKeys.isEmpty()) {
            log.atWarn()
                    .addKeyValue("keys", String.join(", ", modelKeys))
                    .log("Skipping the " + modelSource + " " + what + "; the request carries no model id");
        }
        Future<Map<String, Object>> info = userInfoTags.isEmpty() ? Future.succeededFuture() : userInfo(ctx, headers);
        return info.map(user -> tagged(model, user));
    }

    /**
     * A transport failure is retried, a status is not. Null when not fetched: no api-key, or a failure (logged).
     */
    private Future<Map<String, Object>> userInfo(RequestContext ctx, MultiMap headers) {
        Future<Void> aborted = ctx.aborted();
        String key = headers.get("Api-Key");
        if (key == null) {
            log.warn("Skipping UserInfo {}; the request carries no DIAL API key", what);
            return Future.succeededFuture();
        }
        if (key.isEmpty()) {
            if (onEmptyKey == EmptyKey.SKIP) {
                log.warn("Skipping UserInfo {}; the DIAL API key of the request is empty", what);
                return Future.succeededFuture();
            }
            return Future.failedFuture(new IllegalStateException("empty api-key header"));
        }
        return dial.getUserInfo(ctx, key)
                .map(body -> parseUserInfo(body.getBytes()))
                .recover(ClientGoneException.unlessGone(aborted, e -> {
                    log.atWarn()
                            .addKeyValue("error", e.getMessage())
                            .log("Skipping UserInfo " + what + "; failed to fetch DIAL user info");
                    return Future.succeededFuture();
                }));
    }

    private List<Tagged> tagged(@Nullable String model, @Nullable Map<String, Object> user) {
        var tags = new ArrayList<Tagged>();
        if (model != null) {
            modelKeys.forEach(k -> tags.add(new Tagged(k, modelSource, model)));
        }
        if (user != null) {
            for (var tag : userInfoTags) {
                String v = resolvePath(user, tag.path(), what);
                if (v != null) {
                    tags.add(new Tagged(tag.key(), tag.source(), v));
                }
            }
        }
        return tags;
    }

    static Map<String, Object> parseUserInfo(byte[] body) {
        if (!(Json.parseOrNull(body) instanceof Map<?, ?> top)) {
            throw new IllegalArgumentException("the user info is not a JSON object");
        }
        Object roles = top.get("roles");
        Object project = top.get("project");
        Object claims = top.get("userClaims");
        boolean ok = roles instanceof List<?> list && list.stream().allMatch(r -> r instanceof String);
        if (!ok || project != null && !(project instanceof String) || claims != null && !(claims instanceof Map)) {
            throw new IllegalArgumentException(
                    "the user info does not have roles as strings, project as a string and userClaims as an object");
        }
        var info = new LinkedHashMap<String, Object>();
        info.put("roles", roles);
        info.put("project", project);
        info.put("userClaims", claims);
        top.forEach((k, v) -> info.putIfAbsent((String) k, v));
        return info;
    }

    /**
     * Each "."-separated segment is a member name or an array index (negative from the end). A string is returned as
     * it is, anything else as its JSON text; null when unresolved, which is logged, except under a project or
     * userClaims that is null.
     */
    static @Nullable String resolvePath(Map<String, Object> info, String path, String what) {
        if (path.isEmpty()) {
            return null;
        }
        Object node = info;
        for (String segment : path.split("\\.", -1)) {
            String problem = null;
            if (node instanceof Map<?, ?> object) {
                if (!object.containsKey(segment)) {
                    problem = "no such member";
                }
                node = object.get(segment);
            } else if (node instanceof List<?> list) {
                // whitespace around the index is allowed
                String digits = segment.strip();
                if (!ARRAY_INDEX.matcher(digits).matches()) {
                    problem = "not an integer index";
                } else {
                    long i = digits.length() > 18 ? Long.MAX_VALUE : Long.parseLong(digits);
                    if (i < 0) {
                        i += list.size();
                    }
                    if (i < 0 || i >= list.size()) {
                        problem = "index out of range";
                    } else {
                        node = list.get((int) i);
                    }
                }
            } else {
                problem = "cannot index into a scalar";
            }
            if (problem != null) {
                String field = path.split("\\.", 2)[0];
                if (info.get(field) == null && (field.equals("project") || field.equals("userClaims"))) {
                    return null;
                }
                log.atWarn()
                        .addKeyValue("path", path)
                        .addKeyValue("error", problem)
                        .log("Skipping unresolved " + what + " path");
                return null;
            }
        }
        return Json.text(node);
    }
}
