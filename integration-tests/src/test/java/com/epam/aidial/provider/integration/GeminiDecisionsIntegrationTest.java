package com.epam.aidial.provider.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Gemini Decisions through the service: Gemini Decision on Vertex AI (Application Default Credentials), and on the
 * Gemini API platform when {@code GEMINI_API_KEY} is set. Every request is billed, so they are few and small.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GeminiDecisionsIntegrationTest {

    private static final String QUESTIONS =
            """
            {"damaged": {"type": "noul", "instructions": "Did the item arrive damaged?"},
             "queue": {"type": "choice", "instructions": "Which support queue should handle this message?",
                       "criteria": {"billing": "Payment, invoice, or refund questions.",
                                    "replacements": "Damaged, missing, or wrong items."}},
             "severity": {"type": "score", "instructions": "How severe is the problem?",
                          "criteria": ["Cosmetic", "Minor", "Major"]}}""";

    List<Deployment> deployments() {
        return Catalog.geminiDecisions(Cloud.GCP);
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
                "{\"model\": \"%s\", \"input\": \"The blue mug I ordered arrived cracked.\", \"questions\": %s}"
                        .formatted(model.model(), QUESTIONS),
                Map.of());

        assertTrue(reply.ok(), () -> model + ": HTTP " + reply.status() + ": " + reply.reason());
        JsonNode answers = reply.json().path("answers");
        assertEquals("noul", answers.path("damaged").path("type").asText(), reply.body());
        assertTrue(answers.path("damaged").path("noul").asDouble() > 0.5, reply.body());
        assertEquals("replacements", answers.path("queue").path("choice").asText(), reply.body());
        assertEquals("score", answers.path("severity").path("type").asText(), reply.body());
        assertTrue(reply.json().path("usage").path("total_input_tokens").asInt() > 0, reply.body());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deployments")
    void relaysAnInvalidRequest(Deployment model) {
        Reply reply = model.send(
                "{\"model\": \"%s\", \"input\": \"hi\", \"questions\": {\"q\": {\"type\": \"no-such-type\"}}}"
                        .formatted(model.model()),
                Map.of());

        assertTrue(reply.status() >= 400 && reply.status() < 500, reply.status() + " " + reply.body());
    }
}
