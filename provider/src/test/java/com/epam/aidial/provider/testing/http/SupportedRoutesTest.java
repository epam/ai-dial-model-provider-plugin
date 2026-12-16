package com.epam.aidial.provider.testing.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.provider.openai.ResponsesRoutes;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class SupportedRoutesTest {

    private static HttpTestCase testCase(String path) throws Exception {
        return testCase(Files.createTempFile("case", ".yaml"), path);
    }

    private static HttpTestCase testCase(Path file, String path) throws Exception {
        String yaml = "name: n\n"
                + "request: {method: POST, path: " + path + ", json: {a: 1}}\n"
                + "expect: {status: 200, json: {ok: true}}\n";
        try {
            Files.writeString(file, yaml);
            return HttpTestCase.read(file).getFirst();
        } finally {
            Files.delete(file);
        }
    }

    private static HttpTestCase testCaseBelow(String suiteDirectory, String path) throws Exception {
        Path directory =
                Files.createTempDirectory("suites").resolve("http-tests").resolve(suiteDirectory);
        Files.createDirectories(directory);
        return testCase(directory.resolve("case.yaml"), path);
    }

    @Test
    void theResponsesRoutesAreTheResponsesApi() throws Exception {
        for (var base : ResponsesRoutes.BASES) {
            for (String suffix : new String[] {"", "/input_tokens", "/resp_1", "/resp_1/cancel"}) {
                assertTrue(SupportedRoutes.isResponses(testCase(base + suffix)), base + suffix);
            }
        }
    }

    @Test
    void theFirstRunnerThatAcceptsRunsTheCase() throws Exception {
        assertEquals(
                SupportedRoutes.Runner.RESPONSES,
                SupportedRoutes.runnerOf(testCaseBelow("openai-responses/create", "/openai/v1/responses")));
        assertEquals(SupportedRoutes.Runner.ANTHROPIC, SupportedRoutes.runnerOf(testCase("/anthropic/v1/messages")));
    }

    @Test
    void theRoundTripCasesHaveTheirOwnRunnerWhateverTheirRoute() throws Exception {
        for (String path : new String[] {"/anthropic/v1/messages", "/openai/v1/responses"}) {
            assertEquals(
                    SupportedRoutes.Runner.ROUNDTRIP,
                    SupportedRoutes.runnerOf(testCaseBelow("responses-over-messages/roundtrip/messages", path)));
        }
    }

    @Test
    void theOtherCasesOfTheTranslatorSuitesStayWithTheirRunners() throws Exception {
        assertEquals(
                SupportedRoutes.Runner.TRANSLATE,
                SupportedRoutes.runnerOf(
                        testCaseBelow("responses-over-messages/adapter/request", "/openai/v1/responses")));
        assertEquals(
                SupportedRoutes.Runner.PLUGIN,
                SupportedRoutes.runnerOf(
                        testCaseBelow("responses-over-messages/plugin/request", "/openai/v1/responses")));
        assertEquals(
                SupportedRoutes.Runner.RESPONSES,
                SupportedRoutes.runnerOf(testCaseBelow("openai-responses/create", "/openai/v1/responses")));
    }

    @Test
    void theResponsesApiOfTheOtherMountsIsRunWithTheirMessagesCases() throws Exception {
        for (String suite : new String[] {"vertexai-anthropic/responses", "bedrock-anthropic/responses"}) {
            assertEquals(
                    SupportedRoutes.Runner.ANTHROPIC,
                    SupportedRoutes.runnerOf(testCaseBelow(suite, "/openai/v1/responses")),
                    suite);
        }
    }

    @Test
    void anyOtherRouteIsNotResponses() throws Exception {
        for (String path : new String[] {
            "/openai/deployments/gpt-4/chat/completions",
            "/openai/v1/responses/a/b/c",
            "/openai/v1/responses/a/cancel/x",
            "/anthropic/v1/messages",
            "/"
        }) {
            assertFalse(SupportedRoutes.isResponses(testCase(path)), path);
        }
    }
}
