package com.epam.aidial.provider.credentials;

import com.epam.aidial.provider.credentials.TagSources.Tagged;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fits the {@link Tagged} entries to the limits of a cloud: each change is logged by key or source, never by value.
 */
final class TagFitting {

    private static final Logger log = LoggerFactory.getLogger(TagFitting.class);

    record Rules(
            String what,
            int maxEntries,
            int maxKey,
            UnaryOperator<String> fitKey,
            UnaryOperator<String> fitValue,
            Predicate<String> validKey,
            String invalidKeyMessage) {}

    record Fitted(Tagged tag, String key, String value) {}

    private TagFitting() {}

    static List<Fitted> fit(List<Tagged> tags, Rules rules) {
        var fitted = new ArrayList<Fitted>();
        var changedKeys = new ArrayList<String>();
        var changedValues = new ArrayList<String>();
        var droppedSources = new ArrayList<String>();
        var collisions = new ArrayList<String>();
        List<String> omitted = List.of();
        var taken = new LinkedHashSet<String>();
        for (var i = 0; i < tags.size(); i++) {
            Tagged t = tags.get(i);
            if (fitted.size() == rules.maxEntries()) {
                omitted = tags.subList(i, tags.size()).stream().map(Tagged::key).toList();
                break;
            }
            String k = rules.fitKey().apply(t.key());
            String v = rules.fitValue().apply(t.value());
            if (!k.equals(t.key())) {
                changedKeys.add(t.key());
            }
            if (!v.equals(t.value())) {
                changedValues.add(t.key());
            }
            if (!rules.validKey().test(k)) {
                droppedSources.add(t.source());
                continue;
            }
            if (taken.contains(k)) {
                collisions.add(t.key());
                k = dedupeKey(k, taken, rules.maxKey(), rules.maxEntries());
            }
            taken.add(k);
            fitted.add(new Fitted(t, k, v));
        }
        var adjustments = new ArrayList<String>();
        describe(adjustments, "sanitized key(s)", changedKeys);
        describe(adjustments, "dropped entries (" + rules.invalidKeyMessage() + ")", droppedSources);
        describe(adjustments, "postfixed key(s) colliding with an earlier entry", collisions);
        describe(adjustments, "omitted over the cap of " + rules.maxEntries(), omitted);
        if (!adjustments.isEmpty()) {
            log.warn("Adjusted {}: {}", rules.what(), String.join("; ", adjustments));
        }
        // Unlike the configured keys, the values are expected to be changed: model ids, emails and the like rarely fit
        // the limits as they are.
        if (!changedValues.isEmpty()) {
            log.debug("Sanitized value(s) of {}: {}", rules.what(), String.join(", ", changedValues));
        }
        return fitted;
    }

    private static void describe(List<String> adjustments, String what, List<String> list) {
        if (!list.isEmpty()) {
            adjustments.add(what + ": " + String.join(", ", list));
        }
    }

    /** Cuts at most max characters, by code point; each one is kept or replaced by "_". */
    static String fitChars(String s, int max, IntPredicate allowed) {
        var out = new StringBuilder();
        var count = 0;
        for (int cp : s.codePoints().toArray()) {
            if (count == max) {
                break;
            }
            out.appendCodePoint(allowed.test(cp) ? cp : '_');
            count++;
        }
        return out.toString();
    }

    static String dedupeKey(String k, Set<String> taken, int maxKey, int attempts) {
        int[] cps = k.codePoints().toArray();
        for (var i = 1; i <= attempts; i++) {
            String suffix = "_" + i;
            String c = new String(cps, 0, Math.min(cps.length, maxKey - suffix.length())) + suffix;
            if (!taken.contains(c)) {
                return c;
            }
        }
        return k;
    }
}
