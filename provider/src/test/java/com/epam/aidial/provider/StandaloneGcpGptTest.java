package com.epam.aidial.provider;

import static com.epam.aidial.provider.testing.MockUpstream.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.ModelProviderVerticle;
import com.epam.aidial.provider.testing.RoutesFixture;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The requests of the integration tests of GPT on Vertex AI, sent to the standalone server over HTTP, with the upstream
 * mocked: the GCP vendor in the extra data, no endpoint, and the Vertex AI base URL is the mock. A key stands for the
 * Application Default Credentials, which the server would look up in the environment.
 */
class StandaloneGcpGptTest {

    private static final String GCP_EXTRA_DATA = "{\"vendor\":\"gcp\",\"region\":\"global\",\"project\":\"p1\"}";
    private static final String RESPONSES_PATH = "/projects/p1/locations/global/publishers/openai/v1/responses";
    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json");

    @RegisterExtension
    final RoutesFixture fx = new RoutesFixture();

    private final HttpClient client = HttpClient.newHttpClient();
    private int port;

    @BeforeEach
    void startServer() throws Exception {
        try (var socket = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        var config = Config.from(Map.of("ANTHROPIC_VERTEX_BASE_URL", fx.mock().url()));
        var shim = ModelProviders.server(fx.vertx(), config);
        await(fx.vertx()
                .deployVerticle(
                        new ModelProviderVerticle(shim, ModelProviderVerticle.serverOptions("127.0.0.1", port))));
    }

    private HttpResponse<String> messages(String body) throws Exception {
        var request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/compat/openai/anthropic/v1/messages"))
                .header("Content-Type", "application/json")
                .header("X-Upstream-Extra-Data", GCP_EXTRA_DATA)
                .header("X-Upstream-Key", "k")
                .header("X-DIAL-DEPLOYMENT-ID", "gpt-6.3-astra")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String response(String output) {
        return """
                {"id":"resp_1","object":"response","status":"completed","output":[%s],
                "usage":{"input_tokens":10,"output_tokens":2,"total_tokens":12,
                "input_tokens_details":{"cached_tokens":0,"cache_write_tokens":0},
                "output_tokens_details":{"reasoning_tokens":0}}}"""
                .formatted(output);
    }

    @Test
    void messagesRequestIsAnsweredByTheResponsesApiOfVertexAi() throws Exception {
        var text = "{\"type\":\"message\",\"id\":\"msg_1\",\"role\":\"assistant\",\"status\":\"completed\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":\"5\",\"annotations\":[]}]}";
        fx.mock().reply(RESPONSES_PATH, 200, JSON, response(text));

        var answer = messages(
                "{\"model\":\"gpt-6.3-astra\",\"max_tokens\":4000,\"messages\":[{\"role\":\"user\",\"content\":\"What is 2+3?\"}]}");

        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("\"text\":\"5\""), answer.body());
        var upstream = fx.mock().last();
        assertEquals(RESPONSES_PATH, upstream.path());
        assertEquals("Bearer k", upstream.headers().get("Authorization"));
    }

    @Test
    void messagesRequestWithAToolIsAnsweredWithAToolUse() throws Exception {
        var call = "{\"type\":\"function_call\",\"id\":\"fc_1\",\"call_id\":\"call_1\",\"name\":\"get_weather\","
                + "\"arguments\":\"{}\",\"status\":\"completed\"}";
        fx.mock().reply(RESPONSES_PATH, 200, JSON, response(call));

        var answer = messages(
                """
                {"model":"gpt-6.3-astra","max_tokens":4000,
                "messages":[{"role":"user","content":"What's the weather?"}],
                "tools":[{"name":"get_weather","description":"Weather","input_schema":{"type":"object","properties":{}}}]}""");

        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("\"type\":\"tool_use\""), answer.body());
        assertTrue(answer.body().contains("\"name\":\"get_weather\""), answer.body());
        assertEquals(RESPONSES_PATH, fx.mock().last().path());
    }
}
