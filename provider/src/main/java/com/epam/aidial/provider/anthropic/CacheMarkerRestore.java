package com.epam.aidial.provider.anthropic;

import com.epam.aidial.provider.anthropic.CacheBreakpoints.Block;
import com.epam.aidial.provider.anthropic.CacheBreakpoints.Key;
import com.epam.aidial.provider.anthropic.CacheBreakpoints.Marker;
import com.epam.aidial.provider.anthropic.CacheBreakpoints.Position;
import com.epam.aidial.provider.json.BodyFields;
import com.epam.aidial.provider.json.Json;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Puts cache_control back on the block DIAL Core names in X-DIAL-CACHE-BREAKPOINT-PATH: the end of the prefix it
 * pinned, where the request this one continues had its last marker. Vertex AI serves a request from the region that
 * holds its cache only when the request carries cache_control in the same blocks, and it matches the request by its
 * bytes, while clients like Claude Code move the marker to the newest message on every turn.
 *
 * <p>Only when the request asks for caching after that block and has a marker slot left. The marker copies the
 * longest TTL after the block: a longer TTL may not follow a shorter one, and every marker before the block has at
 * least the TTL of every marker after it. It goes where the request that wrote the cache had it: in its sorted place
 * when the block's keys are sorted, as DIAL Core forwards message blocks, and last otherwise, as clients write it.
 */
final class CacheMarkerRestore {

    private static final int MAX_MARKERS = 4;
    private static final String NAME = "cache_control";
    private static final byte[] MEMBER = ("\"" + NAME + "\":").getBytes(StandardCharsets.UTF_8);
    private static final Set<String> UNMARKABLE = Set.of("thinking", "redacted_thinking");

    private CacheMarkerRestore() {}

    /**
     * Replaces {@code [from, to)} of a member's value with {@code insert}.
     *
     * @param member the body member, e.g. messages
     * @param from   a byte offset within the member's value
     */
    record Splice(String member, int from, int to, byte[] insert) {

        /**
         * Splices the member's value.
         *
         * @return whether the member changed: false when the body no longer has it
         */
        boolean apply(BodyFields fields) {
            byte[] value = fields.get(member);
            if (value == null || to > value.length) {
                return false;
            }
            byte[] out = new byte[value.length - (to - from) + insert.length];
            System.arraycopy(value, 0, out, 0, from);
            System.arraycopy(insert, 0, out, from, insert.length);
            System.arraycopy(value, to, out, from + insert.length, value.length - to);
            fields.set(member, out);
            return true;
        }
    }

    /**
     * @param body the bytes the scanner's offsets index
     * @return null when the block is not to be marked
     */
    static @Nullable Splice plan(CacheBreakpoints scan, BodyFields fields, byte[] body) {
        Position at = scan.restoreAt();
        Block block = scan.target();
        if (at == null || block == null || !markable(block)) {
            return null;
        }
        byte[] template = null;
        int templateTtl = -1;
        // In the order of the prompt, so that of equal TTLs the last marker, like the one the client moved, is copied.
        List<Marker> after = scan.markers().stream()
                .filter(m -> m.block().compareTo(at) > 0)
                .sorted((a, b) -> a.block().compareTo(b.block()))
                .toList();
        for (Marker m : after) {
            if (m.ttlSeconds() >= templateTtl) {
                templateTtl = m.ttlSeconds();
                template = Arrays.copyOfRange(body, m.start(), m.end());
            }
        }
        int markers = scan.markers().size();
        // Automatic caching asks for caching up to the last block, so after this one too.
        byte[] top = fields.get(NAME);
        if (top != null
                && Json.parseOrNull(top) instanceof Map<?, ?> control
                && "ephemeral".equals(control.get("type"))) {
            markers++;
            int ttl = CacheBreakpoints.ttlSeconds(control.get("ttl") instanceof String s ? s : null);
            if (ttl >= templateTtl) {
                templateTtl = ttl;
                template = top;
            }
        }
        if (template == null || markers >= MAX_MARKERS) {
            return null;
        }
        int memberStart = scan.memberStart(at.section());
        String member = at.section().member;
        if (block.string()) {
            // A string is the same tokens as one text block, and DIAL Core hashes both as content[0].
            byte[] text = Arrays.copyOfRange(body, block.start(), block.end());
            byte[] insert =
                    concat(bytes("[{"), MEMBER, template, bytes(",\"text\":"), text, bytes(",\"type\":\"text\"}]"));
            return new Splice(member, block.start() - memberStart, block.end() - memberStart, insert);
        }
        Key next = sorted(block.keys()) ? firstAfter(block.keys()) : null;
        if (next != null) {
            int before = next.offset() - memberStart;
            return new Splice(member, before, before, concat(MEMBER, template, bytes(",")));
        }
        int close = block.end() - memberStart;
        return new Splice(member, close, close, concat(bytes(","), MEMBER, template));
    }

    private static boolean markable(Block block) {
        if (block.string()) {
            return true;
        }
        return !block.keys().isEmpty()
                && block.keys().stream().noneMatch(k -> k.name().equals(NAME))
                && (block.type() == null || !UNMARKABLE.contains(block.type()));
    }

    private static boolean sorted(List<Key> keys) {
        for (int i = 1; i < keys.size(); i++) {
            if (keys.get(i - 1).name().compareTo(keys.get(i).name()) > 0) {
                return false;
            }
        }
        return true;
    }

    /** The first key sorted after cache_control; null when it goes last. */
    private static @Nullable Key firstAfter(List<Key> keys) {
        for (Key k : keys) {
            if (k.name().compareTo(NAME) > 0) {
                return k;
            }
        }
        return null;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
