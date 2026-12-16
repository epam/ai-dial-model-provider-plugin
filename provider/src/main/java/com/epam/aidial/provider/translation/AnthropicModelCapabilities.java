package com.epam.aidial.provider.translation;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * What the Claude model a request names accepts, which the Messages API rejects rather than ignores: how thinking is
 * switched on, whether sampling parameters are taken, how many tokens it can write, and where a system message may
 * stand in the conversation. The one place that knows model names; each capability is decided from the family and
 * version of the name on its own, and an id it does not know is the conservative case (adaptive thinking, no output
 * ceiling known).
 */
record AnthropicModelCapabilities(
        Thinking thinking, boolean takesSampling, OptionalInt maxOutputTokens, SystemMessages systemMessages) {

    /** How the model is asked to think. */
    enum Thinking {
        /** {@code adaptive} only: {@code enabled} with a budget, and {@code disabled}, are refused. */
        ADAPTIVE_ONLY,
        /** {@code adaptive} with an {@code effort}. */
        ADAPTIVE,
        /** {@code enabled} with a token budget. */
        BUDGET
    }

    /** Where a {@code system} message may stand in {@code messages}, once the conversation has started. */
    enum SystemMessages {
        /** Nowhere: the model does not take one. */
        NONE,
        /** After a user turn that carries no tool result: the model may ignore one that follows a tool result. */
        AFTER_USER_TEXT,
        /** After any user turn. */
        AFTER_USER
    }

    private static final AnthropicModelCapabilities UNKNOWN =
            new AnthropicModelCapabilities(Thinking.ADAPTIVE, true, OptionalInt.empty(), SystemMessages.NONE);

    static AnthropicModelCapabilities of(String model) {
        return ModelVersion.parse(model)
                .map(version -> new AnthropicModelCapabilities(
                        thinking(version),
                        !rejectsSampling(version),
                        maxOutputTokens(version),
                        systemMessages(version)))
                .orElse(UNKNOWN);
    }

    /** The family and the version a model name carries: {@code claude-sonnet-4-5-20250929} is sonnet 4.5. */
    record ModelVersion(String family, int major, int minor) {

        private static final Pattern NAME = Pattern.compile("(opus|sonnet|haiku|fable|mythos)-(\\d+)(?:[-.](\\d+))?");
        /** The names of the third generation put the version first: {@code claude-3-7-sonnet}. */
        private static final Pattern OLD_NAME = Pattern.compile("claude-(\\d+)(?:-(\\d+))?-(opus|sonnet|haiku)");

        static Optional<ModelVersion> parse(String model) {
            var name = NAME.matcher(model);
            if (name.find()) {
                return Optional.of(version(name.group(1), name.group(2), name.group(3)));
            }
            var old = OLD_NAME.matcher(model);
            if (old.find()) {
                return Optional.of(version(old.group(3), old.group(1), old.group(2)));
            }
            return Optional.empty();
        }

        private static ModelVersion version(String family, String major, String minor) {
            var isDate = minor != null && minor.length() > 2;
            return new ModelVersion(
                    family, Integer.parseInt(major), minor == null || isDate ? 0 : Integer.parseInt(minor));
        }

        boolean atLeast(int major, int minor) {
            return this.major > major || this.major == major && this.minor >= minor;
        }

        boolean isFamily(String... families) {
            return List.of(families).contains(family);
        }
    }

    private static Thinking thinking(ModelVersion version) {
        if (version.isFamily("fable", "mythos") || version.atLeast(5, 0)) {
            return Thinking.ADAPTIVE_ONLY;
        }
        return version.atLeast(4, 6) ? Thinking.ADAPTIVE : Thinking.BUDGET;
    }

    private static boolean rejectsSampling(ModelVersion version) {
        return version.isFamily("fable", "mythos") || version.atLeast(5, 0);
    }

    private static OptionalInt maxOutputTokens(ModelVersion version) {
        if (version.isFamily("fable", "mythos") || version.atLeast(5, 0)) {
            return OptionalInt.of(128_000);
        }
        if (version.atLeast(4, 6)) {
            return OptionalInt.of(version.isFamily("opus") ? 128_000 : 64_000);
        }
        if (version.atLeast(4, 0)) {
            return OptionalInt.of(version.isFamily("opus") && !version.atLeast(4, 5) ? 32_000 : 64_000);
        }
        return OptionalInt.of(version.atLeast(3, 7) ? 64_000 : 4096);
    }

    private static SystemMessages systemMessages(ModelVersion version) {
        if (version.isFamily("fable", "mythos")) {
            return SystemMessages.AFTER_USER;
        }
        if (version.isFamily("opus")) {
            return version.atLeast(4, 8) ? SystemMessages.AFTER_USER : SystemMessages.NONE;
        }
        if (version.isFamily("sonnet", "haiku")) {
            return version.atLeast(5, 5) ? SystemMessages.AFTER_USER_TEXT : SystemMessages.NONE;
        }
        return SystemMessages.NONE;
    }

    boolean canDisableThinking() {
        return thinking != Thinking.ADAPTIVE_ONLY;
    }
}
