package com.epam.aidial.provider.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The Decisions API of GPT on Azure OpenAI through the service: the typed answers, the refused stream and the cache
 * affinity DIAL Core asks for. Every request is billed, so they are few and small but the cache one.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DecisionsIntegrationTest {

    private static final String BREAKPOINT = "X-Dial-Cache-Breakpoint-Path";
    private static final String EXPIRE_AT = "X-Dial-Cache-Expire-At";
    private static final int THIRTY_MINUTES = 30 * 60;
    private static final int CACHE_RETRIES = 3;

    private static final String QUESTIONS =
            """
            [{"type": "predicate", "name": "damaged", "instructions": "Does the customer report a damaged item?"},
             {"type": "choice", "name": "dept", "instructions": "Which department should handle the ticket?",
              "choices": [{"value": "billing"}, {"value": "shipping"}]},
             {"type": "score", "name": "sev", "instructions": "How severe is the issue?",
              "levels": [{"label": "low"}, {"label": "high"}]}]""";

    List<Deployment> deployments() {
        return Catalog.decisions(Cloud.AZURE);
    }

    private static String body(Deployment model, String input, String questions) {
        return "{\"model\": \"%s\", \"input\": \"%s\", \"questions\": %s}".formatted(model.model(), input, questions);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void answersSimpleQuestion(Deployment model) {
        Answer answer = model.ask("What is 2+3? Answer with the number only.");

        assertTrue(answer.text().contains("5"), () -> model + " answered: " + answer.text());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void answersEveryKindOfQuestion(Deployment model) {
        Reply reply =
                model.send(body(model, "The box arrived crushed and the screen is cracked.", QUESTIONS), Map.of());

        assertTrue(reply.ok(), () -> model + ": HTTP " + reply.status() + ": " + reply.reason());
        JsonNode answers = reply.json().path("answers");
        assertEquals(3, answers.size(), reply.body());
        Set<String> types = IntStream.range(0, answers.size())
                .mapToObj(i -> answers.get(i).path("type").asText())
                .collect(Collectors.toSet());
        assertTrue(Set.of("predicate", "choice", "score", "refusal").containsAll(types), types.toString());
        assertTrue(reply.json().path("usage").path("input_tokens").asInt() > 0, reply.body());
        assertFalse(reply.headers().firstValue(BREAKPOINT).isPresent(), "nothing was asked for");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void refusesStreaming(Deployment model) {
        Reply reply = model.send(
                "{\"model\": \"%s\", \"input\": \"hi\", \"questions\": %s, \"stream\": true}"
                        .formatted(model.model(), QUESTIONS),
                Map.of());

        assertEquals(400, reply.status(), reply.body());
        assertTrue(reply.json().path("error").isObject(), reply.body());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void stampsTheCacheOfLongInput(Deployment model) {
        // The salt keeps a cache warmed by an earlier run from serving the first call.
        String input = "Ticket log " + UUID.randomUUID() + ". "
                + IntStream.rangeClosed(1, 150)
                        .mapToObj(i -> "[%d] Order %d: the parcel arrived on day %d and the customer rated it %d of 5."
                                .formatted(i, i, i % 28 + 1, i % 5 + 1))
                        .collect(Collectors.joining(" "));
        String body = body(
                model,
                input,
                """
                [{"type": "predicate", "name": "damaged", "instructions": "Does the customer report a damaged item?"}]""");
        Map<String, String> asked = Map.of(BREAKPOINT, "x");

        Reply first = model.send(body, asked);
        assertTrue(first.ok(), () -> model + ": HTTP " + first.status() + ": " + first.reason());
        assertTrue(cacheTokens(first, "cache_write_tokens") > 0, first.body());
        assertStamped(first);

        Reply second = first;
        for (var attempt = 0; attempt <= CACHE_RETRIES && cacheTokens(second, "cached_tokens") == 0; attempt++) {
            sleep(2000);
            second = model.send(body, asked);
            assertTrue(second.ok(), second.body());
        }
        assertTrue(cacheTokens(second, "cached_tokens") > 0, second.body());
        assertStamped(second);
    }

    private static int cacheTokens(Reply reply, String field) {
        return reply.json()
                .path("usage")
                .path("input_tokens_details")
                .path(field)
                .asInt();
    }

    private static void assertStamped(Reply reply) {
        assertEquals(
                "prefix.body.input[0]",
                reply.headers().firstValue(BREAKPOINT).orElse(null),
                "the breakpoint of a string input");
        long expireAt = Long.parseLong(reply.headers().firstValue(EXPIRE_AT).orElseThrow());
        long now = System.currentTimeMillis() / 1000;
        assertTrue(
                expireAt >= now + THIRTY_MINUTES - 10 && expireAt <= now + THIRTY_MINUTES + 10,
                "expires at " + expireAt);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
