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
import org.slf4j.event.Level;

/**
 * Fits the {@link Tagged} entries to the limits of a cloud: each change is logged by key or source, never by value.
 */
final class TagFitting {

    private static final Logger log = LoggerFactory.getLogger(TagFitting.class);

    /**
     * @param what the entries as the logs name them, e.g. "AWS STS session tags"
     * @param dropped why an entry is dropped, e.g. "with an empty key"
     * @param valuesLevel how loudly a changed value is logged: a value that the cloud's limits are expected to change
     *     is not worth a warning
     */
    record Rules(
            String what,
            String dropped,
            int maxEntries,
            int maxKey,
            UnaryOperator<String> fitKey,
            UnaryOperator<String> fitValue,
            Predicate<String> validKey,
            Level valuesLevel) {}

    record Fitted(Tagged tag, String key, String value) {}

    private TagFitting() {}

    static List<Fitted> fit(List<Tagged> tags, Rules rules) {
        var fitted = new ArrayList<Fitted>();
        var changedKeys = new ArrayList<String>();
        var changedValues = new ArrayList<String>();
        var droppedSources = new ArrayList<String>();
        var collisions = new ArrayList<String>();
        var taken = new LinkedHashSet<String>();
        for (var i = 0; i < tags.size(); i++) {
            Tagged t = tags.get(i);
            if (fitted.size() == rules.maxEntries()) {
                List<String> omitted =
                        tags.subList(i, tags.size()).stream().map(Tagged::key).toList();
                log.atWarn()
                        .addKeyValue("keys", String.join(", ", omitted))
                        .log(rules.what() + " entry cap reached; omitted configured entries");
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
        warn(Level.WARN, "Sanitized " + rules.what() + " key(s)", "keys", changedKeys);
        warn(rules.valuesLevel(), "Sanitized " + rules.what() + " value(s)", "keys", changedValues);
        warn(Level.WARN, "Dropped " + rules.what() + " " + rules.dropped(), "sources", droppedSources);
        warn(
                Level.WARN,
                "Postfixed " + rules.what() + " whose sanitized key collides with an earlier entry",
                "keys",
                collisions);
        return fitted;
    }

    private static void warn(Level level, String message, String attribute, List<String> list) {
        if (!list.isEmpty()) {
            log.atLevel(level).addKeyValue(attribute, String.join(", ", list)).log(message);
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
