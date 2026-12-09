package com.epam.aidial.provider.anthropic;

import com.epam.aidial.provider.json.BodyFields;
import com.epam.aidial.provider.json.Json;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class CloudBody {

    // JSON strings: the SDKs' default anthropic_version of each cloud
    private static final String VERTEX_LEGACY_VERSION = "\"vertex-2023-10-16\"";
    private static final String PLATFORM_JSON_VERSION = "\"2026-10-21\"";
    private static final String BEDROCK_LEGACY_VERSION = "\"bedrock-2023-05-31\"";

    private static final String PLATFORM_VERSION = "2026-10-21";
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private CloudBody() {}

    /**
     * @param betas the anthropic-beta header as it goes upstream; Bedrock invoke-model takes its flags in the body
     * @param version the anthropic-version header of the client, which is not sent upstream
     */
    static boolean adapt(
            BodyFields fields, Target target, Endpoint endpoint, @Nullable String betas, @Nullable String version) {
        return switch (target) {
            case Target.Vertex ignored -> adaptToVertex(fields, endpoint, version);
            case Target.Bedrock aws -> adaptToBedrock(fields, aws, betas, version);
            case Target.Foundry ignored -> false;
            case Target.Platform ignored -> false;
        };
    }

    private static boolean adaptToVertex(BodyFields fields, Endpoint endpoint, @Nullable String version) {
        var changed = false;
        if (endpoint == Endpoint.MESSAGES) {
            fields.delete("model"); // count_tokens keeps it
            changed = true;
        }
        if (!fields.has("anthropic_version")) {
            fields.set("anthropic_version", cloudVersion(version, VERTEX_LEGACY_VERSION));
            changed = true;
        }
        return changed;
    }

    /**
     * The client speaks the Anthropic Platform's Messages API, as its anthropic-version header says. Vertex AI and
     * Bedrock take the version of that API from 2026-10-21 on, and their own legacy one for every earlier or unreadable
     * version.
     */
    private static String cloudVersion(@Nullable String clientVersion, String legacy) {
        var date = clientVersion == null ? "" : clientVersion.strip();
        var platform = DATE.matcher(date).matches() && date.compareTo(PLATFORM_VERSION) >= 0;
        return platform ? PLATFORM_JSON_VERSION : legacy;
    }

    private static boolean adaptToBedrock(
            BodyFields fields, Target.Bedrock aws, @Nullable String betas, @Nullable String version) {
        if (!aws.invokeApi()) {
            return false;
        }
        fields.delete("model");
        fields.delete("stream");
        if (!fields.has("anthropic_version")) {
            fields.set("anthropic_version", cloudVersion(version, BEDROCK_LEGACY_VERSION));
        }
        if (betas != null && !betas.isEmpty() && !fields.has("anthropic_beta")) {
            fields.set("anthropic_beta", Json.encode(List.of(betas.split(",", -1))));
        }
        return true;
    }
}
