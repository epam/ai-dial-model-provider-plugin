package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.api.RequestContext;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.credentials.TagFitting.Fitted;
import com.epam.aidial.provider.credentials.TagSources.EmptyKey;
import com.epam.aidial.provider.credentials.TagSources.Tagged;
import com.epam.aidial.provider.upstream.ClientGoneException;
import com.epam.aidial.provider.upstream.CredentialsUnavailableException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.Level;
import software.amazon.awssdk.services.sts.model.Tag;

/**
 * AWS_SESSION_TAGS maps each tag key to its value source: the request's model ("Bedrock.modelId") or a path into the
 * DIAL user info ("UserInfo.&lt;path&gt;"). In this process it is always an object of strings.
 */
public final class AwsSessionTags {

    static final String MODEL_SOURCE = "Bedrock.modelId";
    static final String PROJECT_SOURCE = "UserInfo.project";

    // AWS's limits (https://docs.aws.amazon.com/IAM/latest/UserGuide/id_session-tags.html).
    static final int MAX_TAGS = 50;
    static final int MAX_TAG_KEY = 128;
    static final int MAX_TAG_VALUE = 256;
    static final int MAX_ROLE_SESSION_NAME = 64;

    private static final String WHAT = "AWS STS session tags";

    private static final TagFitting.Rules RULES = new TagFitting.Rules(
            WHAT,
            "with an empty key",
            MAX_TAGS,
            MAX_TAG_KEY,
            key -> fitTag(key, MAX_TAG_KEY),
            value -> fitTag(value, MAX_TAG_VALUE),
            key -> !key.isEmpty(),
            Level.WARN);

    private final TagSources sources;

    AwsSessionTags(Map<String, String> entries, DialApi dial) {
        this.sources = new TagSources(entries, MODEL_SOURCE, WHAT, EmptyKey.FAIL, dial);
    }

    /** Null when AWS_SESSION_TAGS tags nothing. */
    public static @Nullable AwsSessionTags of(Config config, DialApi dial) {
        return config.sessionTags() == null ? null : new AwsSessionTags(config.sessionTags(), dial);
    }

    public static boolean usesUserInfo(Config config) {
        return TagSources.usesUserInfo(config.sessionTags());
    }

    /**
     * model is null when the request has none (a route without a body, or a body whose model is no string). Fails with
     * a {@link CredentialsUnavailableException}, or ClientGoneException when the client goes.
     *
     * @param headers the request's headers: the user info is that of their API key
     */
    public Future<AwsCredentials.Session> resolve(RequestContext ctx, MultiMap headers, @Nullable String model) {
        return sources.resolve(ctx, headers, model)
                .map(AwsSessionTags::fit)
                .recover(e -> Future.failedFuture(
                        e instanceof ClientGoneException
                                ? e
                                : new CredentialsUnavailableException(
                                        CredentialsUnavailableException.Source.SESSION_TAGS, e)));
    }

    /** The session is named after the first project tag sent. */
    static AwsCredentials.Session fit(List<Tagged> tags) {
        List<Fitted> fitted = TagFitting.fit(tags, RULES);
        String project = fitted.stream()
                .filter(f -> f.tag().source().equals(PROJECT_SOURCE))
                .map(Fitted::value)
                .findFirst()
                .orElse(null);
        List<Tag> sent = fitted.stream()
                .map(f -> Tag.builder().key(f.key()).value(f.value()).build())
                .toList();
        return new AwsCredentials.Session(roleSessionName(project), sent);
    }

    /** AWS allows [\p{L}\p{Z}\p{N}_.:/=+\-@]; any other character becomes "_". Cut to max characters. */
    static String fitTag(String s, int max) {
        return TagFitting.fitChars(
                s, max, cp -> isLetterOrNumber(cp) || isSeparator(cp) || "_.:/=+-@".indexOf(cp) >= 0);
    }

    /**
     * "Project_&lt;project&gt;" fitted to STS's [\w+=,.@-] (Unicode letters and numbers, and "_") and 64 characters.
     * Without a project (null, empty or the text "null") it is the default name.
     */
    static String roleSessionName(String project) {
        if (project == null || project.isEmpty() || project.equals("null")) {
            return AwsCredentials.DEFAULT_ROLE_SESSION_NAME;
        }
        int[] cps = ("Project_" + project)
                .codePoints()
                .map(c -> isLetterOrNumber(c) || "_+=,.@-".indexOf(c) >= 0 ? c : '_')
                .toArray();
        return new String(cps, 0, Math.min(cps.length, MAX_ROLE_SESSION_NAME));
    }

    /** Unicode's L and N categories. */
    private static boolean isLetterOrNumber(int cp) {
        return switch (Character.getType(cp)) {
            case Character.UPPERCASE_LETTER,
                    Character.LOWERCASE_LETTER,
                    Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER,
                    Character.OTHER_LETTER,
                    Character.DECIMAL_DIGIT_NUMBER,
                    Character.LETTER_NUMBER,
                    Character.OTHER_NUMBER -> true;
            default -> false;
        };
    }

    /** Unicode's Z category. */
    private static boolean isSeparator(int cp) {
        return switch (Character.getType(cp)) {
            case Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        };
    }
}
