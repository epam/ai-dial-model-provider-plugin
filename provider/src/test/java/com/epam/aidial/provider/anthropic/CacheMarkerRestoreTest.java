package com.epam.aidial.provider.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.epam.aidial.provider.api.MessagesCachePath;
import com.epam.aidial.provider.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** {@link CacheMarkerRestore}: the bytes of the member that goes to Vertex AI. */
class CacheMarkerRestoreTest {

    private static final String CC = "{\"type\":\"ephemeral\"}";
    private static final String CC_1H = "{\"type\":\"ephemeral\",\"ttl\":\"1h\"}";
    private static final String FIRST = "prefix.body.messages[0].content[0]";

    /**
     * @param member   the member the marker goes into
     * @param expected the member after the restore; null when nothing changes
     */
    record Case(String body, String path, String member, String expected) {}

    /** The previous request's turn, the answer and a new turn: the shape that continues a marked first turn. */
    private static String turns(String first, String last) {
        return "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":" + first
                + "},{\"role\":\"assistant\",\"content\":[{\"text\":\"answer\",\"type\":\"text\"}]},"
                + "{\"role\":\"user\",\"content\":[" + last + "]}]}";
    }

    private static String messages(String first) {
        return "[{\"role\":\"user\",\"content\":" + first
                + "},{\"role\":\"assistant\",\"content\":[{\"text\":\"answer\",\"type\":\"text\"}]},"
                + "{\"role\":\"user\",\"content\":[";
    }

    static Stream<Arguments> cases() {
        String sortedLast = "{\"cache_control\":" + CC + ",\"text\":\"new\",\"type\":\"text\"}";
        Map<String, Case> cases = new LinkedHashMap<>();
        cases.put(
                "message block as DIAL Core forwards it: keys sorted, the marker in its sorted place",
                new Case(
                        turns("[{\"text\":\"doc\",\"type\":\"text\"}]", sortedLast),
                        FIRST,
                        "messages",
                        messages("[{\"cache_control\":" + CC + ",\"text\":\"doc\",\"type\":\"text\"}]") + sortedLast
                                + "]}]"));
        String clientLast = "{\"type\":\"text\",\"text\":\"new\",\"cache_control\":" + CC + "}";
        cases.put(
                "block in the client's order: the marker last, as Claude Code writes it",
                new Case(
                        turns("[{\"type\":\"text\",\"text\":\"doc\"}]", clientLast),
                        FIRST,
                        "messages",
                        messages("[{\"type\":\"text\",\"text\":\"doc\",\"cache_control\":" + CC + "}]") + clientLast
                                + "]}]"));
        cases.put(
                "string content becomes one text block",
                new Case(
                        turns("\"doc\"", sortedLast),
                        FIRST,
                        "messages",
                        messages("[{\"cache_control\":" + CC + ",\"text\":\"doc\",\"type\":\"text\"}]") + sortedLast
                                + "]}]"));
        String twoLast = "{\"cache_control\":" + CC_1H + ",\"text\":\"new\",\"type\":\"text\"},{\"cache_control\":" + CC
                + ",\"text\":\"next\",\"type\":\"text\"}";
        cases.put(
                "the longest TTL after the block, its bytes as they are",
                new Case(
                        turns("[{\"text\":\"doc\",\"type\":\"text\"}]", twoLast),
                        FIRST,
                        "messages",
                        messages("[{\"cache_control\":" + CC_1H + ",\"text\":\"doc\",\"type\":\"text\"}]") + twoLast
                                + "]}]"));
        cases.put(
                "automatic caching asks for caching after the block",
                new Case(
                        "{\"model\":\"m\",\"cache_control\":" + CC_1H
                                + ",\"messages\":[{\"role\":\"user\",\"content\":[{\"text\":\"doc\",\"type\":\"text\"}]},"
                                + "{\"role\":\"user\",\"content\":\"new\"}]}",
                        FIRST,
                        "messages",
                        "[{\"role\":\"user\",\"content\":[{\"cache_control\":" + CC_1H
                                + ",\"text\":\"doc\",\"type\":\"text\"}]},{\"role\":\"user\",\"content\":\"new\"}]"));
        cases.put(
                "a system block in the client's order",
                new Case(
                        "{\"model\":\"m\",\"system\":[{\"type\":\"text\",\"text\":\"sys\"}],\"messages\":"
                                + "[{\"role\":\"user\",\"content\":[" + clientLast + "]}]}",
                        "prefix.body.system[0]",
                        "system",
                        "[{\"type\":\"text\",\"text\":\"sys\",\"cache_control\":" + CC + "}]"));
        cases.put(
                "whitespace stays",
                new Case(
                        turns("[ { \"type\": \"text\", \"text\": \"doc\" } ]", clientLast),
                        FIRST,
                        "messages",
                        messages("[ { \"type\": \"text\", \"text\": \"doc\" ,\"cache_control\":" + CC + "} ]")
                                + clientLast + "]}]"));
        String none = null;
        cases.put(
                "markers only before the block",
                new Case(
                        "{\"model\":\"m\",\"system\":[{\"text\":\"s\",\"cache_control\":" + CC + "}],"
                                + "\"messages\":[{\"role\":\"user\",\"content\":[{\"text\":\"doc\",\"type\":\"text\"}]}]}",
                        FIRST,
                        "messages",
                        none));
        cases.put(
                "already marked",
                new Case(
                        turns("[{\"cache_control\":" + CC_1H + ",\"text\":\"doc\",\"type\":\"text\"}]", sortedLast),
                        FIRST,
                        "messages",
                        none));
        cases.put(
                "a thinking block cannot carry a marker",
                new Case(
                        turns("[{\"signature\":\"s\",\"thinking\":\"t\",\"type\":\"thinking\"}]", sortedLast),
                        FIRST,
                        "messages",
                        none));
        String threeSystem = "\"system\":[{\"text\":\"a\",\"cache_control\":" + CC
                + "},{\"text\":\"b\",\"cache_control\":" + CC + "},{\"text\":\"c\",\"cache_control\":" + CC + "}],";
        cases.put(
                "four markers already",
                new Case(
                        turns("[{\"text\":\"doc\",\"type\":\"text\"}]", sortedLast)
                                .replace("{\"model\":\"m\",", "{\"model\":\"m\"," + threeSystem),
                        FIRST,
                        "messages",
                        none));
        String nestedLast = "{\"content\":[{\"cache_control\":" + CC
                + ",\"text\":\"out\",\"type\":\"text\"}],\"tool_use_id\":\"t\",\"type\":\"tool_result\"}";
        String twoSystem = "\"system\":[{\"text\":\"a\",\"cache_control\":" + CC
                + "},{\"text\":\"b\",\"cache_control\":" + CC + "}],";
        cases.put(
                "four markers with one inside a tool result",
                new Case(
                        turns("[{\"text\":\"doc\",\"type\":\"text\"}]", nestedLast + "," + sortedLast)
                                .replace("{\"model\":\"m\",", "{\"model\":\"m\"," + twoSystem),
                        FIRST,
                        "messages",
                        none));
        cases.put(
                "path out of range",
                new Case(
                        turns("[{\"text\":\"doc\",\"type\":\"text\"}]", sortedLast),
                        "prefix.body.messages[7].content[0]",
                        "messages",
                        none));
        return cases.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void restore(String name, Case c) {
        byte[] received = c.body().getBytes(StandardCharsets.UTF_8);
        MessagesCachePath path = MessagesCachePath.parse(c.path()).orElseThrow();
        ClientBody body = ClientBody.parse(received, Endpoint.MESSAGES, path);
        if (c.expected() == null) {
            assertNull(body.restore());
            return;
        }
        assertNotNull(body.restore());
        body.restore().apply(body.fields());
        assertEquals(c.expected(), new String(body.fields().get(c.member()), StandardCharsets.UTF_8));
        assertNotNull(Json.parseOrNull(body.fields().encode()), "still one JSON object");
    }
}
