package com.epam.aidial.provider.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * TypeSafe System One through the service: Microsoft-Decision on Microsoft Foundry (by API key and by the default Azure
 * credential), and Jev on TypeSafe's platform when {@code TYPESAFE_API_KEY} is set. Every request is billed, so they
 * are few and small.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
// Microsoft-Decision on Foundry is throttled to about one request in a few seconds: one at a time get through.
@Execution(ExecutionMode.SAME_THREAD)
class SystemOneIntegrationTest {

    private static final String QUESTIONS =
            """
            {"billing": {"type": "noul", "instructions": "Is this message about billing?"},
             "tone": {"type": "choice", "instructions": "What is the tone of this message?",
                      "criteria": {"angry": "An upset or hostile message", "calm": "A neutral or polite message"}},
             "urgency": {"type": "score", "instructions": "How urgent is this message?",
                         "criteria": ["Can wait", "Needs attention this week", "Needs attention today"]}}""";

    List<Deployment> deployments() {
        return List.of(Cloud.AZURE, Cloud.TYPESAFE).stream()
                .flatMap(cloud -> Catalog.systemOne(cloud).stream())
                .toList();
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
        Reply reply = model.send(
                "{\"model\": \"%s\", \"state\": \"I was charged twice for my subscription. Please refund the extra charge.\", \"questions\": %s}"
                        .formatted(model.model(), QUESTIONS),
                Map.of());

        assertTrue(reply.ok(), () -> model + ": HTTP " + reply.status() + ": " + reply.reason());
        JsonNode answers = reply.json().path("answers");
        assertEquals("noul", answers.path("billing").path("type").asText(), reply.body());
        assertTrue(answers.path("billing").path("noul").asDouble() > 0.5, reply.body());
        assertEquals("choice", answers.path("tone").path("type").asText(), reply.body());
        assertEquals("score", answers.path("urgency").path("type").asText(), reply.body());
        assertTrue(reply.json().path("usage").path("input_tokens").asInt() > 0, reply.body());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void relaysAnInvalidRequest(Deployment model) {
        Reply reply = model.send("{\"model\": \"%s\", \"state\": \"hi\"}".formatted(model.model()), Map.of());

        assertTrue(reply.status() >= 400 && reply.status() < 500, reply.status() + " " + reply.body());
    }
}
