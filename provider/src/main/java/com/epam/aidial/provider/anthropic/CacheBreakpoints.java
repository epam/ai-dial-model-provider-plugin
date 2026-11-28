package com.epam.aidial.provider.anthropic;

import com.epam.aidial.provider.api.BodyPath;
import com.epam.aidial.provider.api.CacheBreakpoint;
import com.epam.aidial.provider.api.MessagesCachePath;
import com.epam.aidial.provider.json.BodyFields;
import com.epam.aidial.provider.json.Json;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The candidates are collected in the one {@link BodyFields#parse} pass, so the prompt is not parsed again. They arrive
 * in the order of the body's members, which says nothing about the prompt: {@link #breakpoint} puts them in the order
 * of the prompt, tools, system and messages.
 *
 * <p>The same pass records what {@link CacheMarkerRestore} needs: every ephemeral marker at any depth, and where the
 * block to be marked again sits in the body.
 */
final class CacheBreakpoints implements BodyFields.MemberScanner {

    private static final int DEFAULT_TTL_SECONDS = 5 * 60; // Claude's default cache TTL

    /** In the order of the prompt, not of the request body: {@link #breakpoint} goes by the declaration order. */
    enum Section {
        TOOLS("tools"),
        SYSTEM("system"),
        MESSAGE_CONTENT("messages");

        /** The body member the section's blocks are in. */
        final String member;

        Section(String member) {
            this.member = member;
        }
    }

    /**
     * A block's place in the prompt.
     *
     * @param message the message's index for {@link Section#MESSAGE_CONTENT}, else 0
     */
    record Position(Section section, int message, int index) implements Comparable<Position> {

        private static final Comparator<Position> ORDER = Comparator.comparing(Position::section)
                .thenComparingInt(Position::message)
                .thenComparingInt(Position::index);

        static Position of(MessagesCachePath path) {
            return switch (path) {
                case MessagesCachePath.Tool tool -> new Position(Section.TOOLS, 0, tool.index());
                case MessagesCachePath.SystemBlock system -> new Position(Section.SYSTEM, 0, system.index());
                case MessagesCachePath.MessageBlock block ->
                    new Position(Section.MESSAGE_CONTENT, block.message(), block.index());
            };
        }

        @Override
        public int compareTo(Position other) {
            return ORDER.compare(this, other);
        }
    }

    /**
     * @param message the message's index for {@link Section#MESSAGE_CONTENT}, else 0
     * @param marked  carries an ephemeral cache_control
     */
    record Candidate(Section section, int message, int index, boolean marked, @Nullable String ttl) {

        BodyPath path() {
            BodyPath root = BodyPath.ROOT;
            return switch (section) {
                case TOOLS -> root.member("tools").index(index);
                case SYSTEM -> root.member("system").index(index);
                case MESSAGE_CONTENT ->
                    root.member("messages").index(message).member("content").index(index);
            };
        }
    }

    /**
     * An ephemeral cache_control at any depth of a block: a block inside a tool_result can carry one.
     *
     * @param block the top-level block it is in
     * @param start the byte offset of its value in the body
     * @param end   the byte offset after its value
     */
    record Marker(Position block, int start, int end, int ttlSeconds) {}

    /**
     * A member name of a block and the byte offset of its opening quote in the body.
     */
    record Key(String name, int offset) {}

    /**
     * The block to be marked again, as it sits in the body.
     *
     * @param start  the byte offset of its opening brace, or of the string where an array is expected
     * @param end    the byte offset of its closing brace, or after the string
     * @param keys   its member names in the order of the body; empty for a string
     * @param type   the value of its type member, if a string
     * @param string a string where an array of blocks is expected
     */
    record Block(int start, int end, List<Key> keys, @Nullable String type, boolean string) {}

    private final List<Candidate> candidates = new ArrayList<>();
    private final List<Marker> markers = new ArrayList<>();
    private final Map<Section, Integer> memberStarts = new EnumMap<>(Section.class);
    private final @Nullable Position restoreAt;
    private @Nullable Block target;

    CacheBreakpoints() {
        this(null);
    }

    /**
     * @param restoreAt the block to record for {@link CacheMarkerRestore}; null records none
     */
    CacheBreakpoints(@Nullable MessagesCachePath restoreAt) {
        this.restoreAt = restoreAt == null ? null : Position.of(restoreAt);
    }

    @Override
    public boolean scan(String name, JsonParser parser) throws IOException {
        switch (name) {
            case "tools" -> blocks(parser, Section.TOOLS, 0);
            case "system" -> blocks(parser, Section.SYSTEM, 0);
            case "messages" -> messages(parser);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Null when the request carries no breakpoint. */
    @Nullable
    CacheBreakpoint breakpoint(BodyFields fields) {
        if (fields.isNull("messages")) {
            return null;
        }
        // Stable: a section keeps the order of its blocks, and the messages that of the conversation.
        candidates.sort(Comparator.comparing(Candidate::section));
        Candidate last = null;
        int ttl = 0;
        for (Candidate c : candidates) {
            if (c.marked()) {
                ttl = Math.max(ttl, ttlSeconds(c.ttl()));
                last = c;
            }
        }
        // Automatic caching: Anthropic caches the longest cacheable prefix, so the last candidate is the breakpoint.
        byte[] top = fields.get("cache_control");
        if (!candidates.isEmpty() && BodyFields.truthy(top)) {
            if (!(Json.parseOrNull(top) instanceof Map<?, ?> control)) {
                return null;
            }
            ttl = Math.max(ttl, ttlSeconds(control.get("ttl") instanceof String s ? s : null));
            last = candidates.getLast();
        }
        return last == null ? null : new CacheBreakpoint(last.path(), ttl);
    }

    /** The block of the constructor's path, when the body has it. */
    @Nullable
    Position restoreAt() {
        return target == null ? null : restoreAt;
    }

    @Nullable
    Block target() {
        return target;
    }

    /** In the order of the body's members, not of the prompt. */
    List<Marker> markers() {
        return markers;
    }

    /** The byte offset in the body of the section's member value. */
    int memberStart(Section section) {
        return memberStarts.get(section);
    }

    static int ttlSeconds(@Nullable String ttl) {
        if (ttl == null || ttl.isEmpty()) {
            return DEFAULT_TTL_SECONDS;
        }
        char unit = ttl.charAt(ttl.length() - 1);
        long unitSeconds =
                switch (unit) {
                    case 'h' -> 3600;
                    case 'm' -> 60;
                    case 's' -> 1;
                    default -> 0;
                };
        if (unitSeconds == 0) {
            return DEFAULT_TTL_SECONDS;
        }
        try {
            int amount = Integer.parseInt(ttl.substring(0, ttl.length() - 1).strip());
            return amount > 0 ? (int) Math.min(Integer.MAX_VALUE, amount * unitSeconds) : DEFAULT_TTL_SECONDS;
        } catch (NumberFormatException e) {
            return DEFAULT_TTL_SECONDS;
        }
    }

    /**
     * A scalar where an array is expected counts as a one-element array, the way DIAL Core hashes it; null counts as
     * none.
     */
    private void blocks(JsonParser parser, Section section, int message) throws IOException {
        JsonToken token = parser.currentToken();
        if (section != Section.MESSAGE_CONTENT) {
            memberStarts.put(section, offset(parser));
        }
        if (token == JsonToken.VALUE_NULL) {
            return;
        }
        if (token != JsonToken.START_ARRAY) {
            candidates.add(new Candidate(section, message, 0, false, null));
            if (token == JsonToken.VALUE_STRING && isTarget(section, message, 0)) {
                int start = offset(parser);
                parser.finishToken(); // a string is read lazily: its end is known only once finished
                target = new Block(start, (int) parser.currentLocation().getByteOffset(), List.of(), null, true);
            } else {
                parser.skipChildren();
            }
            return;
        }
        for (int i = 0; parser.nextToken() != JsonToken.END_ARRAY; i++) {
            candidates.add(block(parser, new Position(section, message, i)));
        }
    }

    private boolean isTarget(Section section, int message, int index) {
        return restoreAt != null && restoreAt.equals(new Position(section, message, index));
    }

    /** Leaves the parser on the block's last token. */
    private Candidate block(JsonParser parser, Position position) throws IOException {
        Section section = position.section();
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new Candidate(section, position.message(), position.index(), false, null);
        }
        int start = offset(parser);
        List<Key> keys = position.equals(restoreAt) ? new ArrayList<>() : null;
        String type = null;
        CacheControl control = new CacheControl(null, null);
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            String name = parser.currentName();
            if (keys != null) {
                keys.add(new Key(name, offset(parser)));
            }
            JsonToken value = parser.nextToken();
            if (name.equals("cache_control") && value == JsonToken.START_OBJECT) {
                control = marker(parser, position);
            } else if (name.equals("type") && value == JsonToken.VALUE_STRING) {
                type = parser.getText();
            } else {
                nestedMarkers(parser, position);
            }
        }
        if (keys != null) {
            target = new Block(start, offset(parser), List.copyOf(keys), type, false);
        }
        boolean marked = "ephemeral".equals(control.type());
        return new Candidate(section, position.message(), position.index(), marked, marked ? control.ttl() : null);
    }

    /** Reads a cache_control object and records it when ephemeral. Leaves the parser on the object's last token. */
    private CacheControl marker(JsonParser parser, Position block) throws IOException {
        int start = offset(parser);
        CacheControl control = cacheControl(parser);
        if ("ephemeral".equals(control.type())) {
            int end = (int) parser.currentLocation().getByteOffset();
            markers.add(new Marker(block, start, end, ttlSeconds(control.ttl())));
        }
        return control;
    }

    /**
     * Records the ephemeral markers at any depth of the value, like a block inside a tool_result. A loop, not a
     * recursion: the nesting may be deep. Leaves the parser on the value's last token.
     */
    private void nestedMarkers(JsonParser parser, Position block) throws IOException {
        if (!parser.currentToken().isStructStart()) {
            return;
        }
        int depth = 1;
        while (depth > 0) {
            JsonToken token = parser.nextToken();
            if (token == JsonToken.FIELD_NAME && parser.currentName().equals("cache_control")) {
                if (parser.nextToken() == JsonToken.START_OBJECT) {
                    marker(parser, block);
                } else {
                    parser.skipChildren();
                }
            } else if (token.isStructStart()) {
                depth++;
            } else if (token.isStructEnd()) {
                depth--;
            }
        }
    }

    private static int offset(JsonParser parser) {
        return (int) parser.currentTokenLocation().getByteOffset();
    }

    private record CacheControl(@Nullable String type, @Nullable String ttl) {}

    /** Leaves the parser on the object's last token. */
    private static CacheControl cacheControl(JsonParser parser) throws IOException {
        String type = null;
        String ttl = null;
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            String member = parser.currentName();
            JsonToken value = parser.nextToken();
            if (value == JsonToken.VALUE_STRING && member.equals("type")) {
                type = parser.getText();
            } else if (value == JsonToken.VALUE_STRING && member.equals("ttl")) {
                ttl = parser.getText();
            } else {
                parser.skipChildren();
            }
        }
        return new CacheControl(type, ttl);
    }

    /** A non-array messages yields none, as DIAL Core does not normalize it either. */
    private void messages(JsonParser parser) throws IOException {
        memberStarts.put(Section.MESSAGE_CONTENT, offset(parser));
        if (parser.currentToken() != JsonToken.START_ARRAY) {
            parser.skipChildren();
            return;
        }
        for (int i = 0; parser.nextToken() != JsonToken.END_ARRAY; i++) {
            if (parser.currentToken() != JsonToken.START_OBJECT) {
                parser.skipChildren();
                continue;
            }
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                String name = parser.currentName();
                parser.nextToken();
                if (name.equals("content")) {
                    blocks(parser, Section.MESSAGE_CONTENT, i);
                } else {
                    parser.skipChildren();
                }
            }
        }
    }
}
