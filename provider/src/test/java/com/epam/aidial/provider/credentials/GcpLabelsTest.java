package com.epam.aidial.provider.credentials;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.epam.aidial.provider.credentials.TagSources.Tagged;
import com.epam.aidial.provider.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** gcp-labels: labels fitted to the GCP limits of the partner models, and encoded as the header. */
class GcpLabelsTest {

    private static Tagged label(String key, String value) {
        return new Tagged(key, GcpLabels.MODEL_SOURCE, value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> sent(Tagged... labels) {
        String header = GcpLabels.encode(List.of(labels));
        if (header == null) {
            return null;
        }
        var json = new String(Base64.getDecoder().decode(header), StandardCharsets.UTF_8);
        return (Map<String, String>) Json.parse(json);
    }

    @ParameterizedTest
    @CsvSource({
        "best-model,best-model",
        "Best_Model,best_model",
        "Jane.Doe@example.com,jane_doe_at_example_com",
        "gemini-2.5-flash,gemini-2_5-flash",
        "Ünïcödé,ünïcödé",
        "项目,项目",
        "x²,x²"
    })
    void valueIsLowercasedAndSanitized(String value, String expected) {
        assertEquals(Map.of("key", expected), sent(label("key", value)));
    }

    @Test
    void jsonValueIsSanitizedToo() {
        assertEquals(Map.of("key", "__a____b__"), sent(label("key", "[\"a\", \"b\"]")));
    }

    @Test
    void keyIsSanitizedLikeValue() {
        assertEquals(Map.of("my_project", "v"), sent(label("My.Project", "v")));
    }

    @Test
    void emptyValueIsKept() {
        assertEquals(Map.of("key", ""), sent(label("key", "")));
    }

    @Test
    void keyAndValueAreCutAt63Characters() {
        assertEquals(Map.of("k".repeat(63), "v".repeat(63)), sent(label("k".repeat(100), "v".repeat(100))));
    }

    @Test
    void cutIsByCharacterNotByUtf16Unit() {
        String value = sent(label("k", "ð".repeat(100))).get("k");

        assertEquals(63, value.codePointCount(0, value.length()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1project", "_project", "-project", "@"})
    void keyNotStartingWithLetterIsDropped(String key) {
        assertNull(sent(label(key, "v")));
    }

    @Test
    void atMost32LabelsAreSent() {
        var labels = new ArrayList<Tagged>();
        for (var i = 0; i < 40; i++) {
            labels.add(label("k" + i, "v"));
        }
        var fitted = sent(labels.toArray(Tagged[]::new));

        assertEquals(32, fitted.size());
        assertEquals("k31", List.copyOf(fitted.keySet()).get(31));
    }

    @Test
    void collidingKeysArePostfixed() {
        assertEquals(
                Map.of("project", "a", "project_1", "b", "project_2", "c"),
                sent(label("project", "a"), label("Project", "b"), label("PROJECT", "c")));
        assertEquals(
                List.of("k".repeat(63), "k".repeat(61) + "_1"),
                List.copyOf(sent(label("k".repeat(63) + "a", "v"), label("k".repeat(63) + "b", "v"))
                        .keySet()));
    }

    @Test
    void noLabelsIsNoHeader() {
        assertNull(GcpLabels.encode(List.of()));
    }

    @Test
    void headerIsStandardBase64OfTheJson() {
        assertEquals(
                Base64.getEncoder().encodeToString("{\"a\":\"b\"}".getBytes(StandardCharsets.UTF_8)),
                GcpLabels.encode(List.of(label("a", "b"))));
    }
}
