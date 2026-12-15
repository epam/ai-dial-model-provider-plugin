package com.epam.aidial.provider.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.core.Routes;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.credentials.GcpLabels;
import com.epam.aidial.provider.testing.RoutesFixture;
import com.epam.aidial.provider.upstream.UpstreamClient;
import io.vertx.core.Future;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** gcp-labels on the vertexai route: the labels of the generation, as the header of a partner model. */
class VertexLabelsRoutesTest {

    private static final String LABELS =
            """
            {"application":"Vertex.modelId","project":"UserInfo.project","employee":"UserInfo.userClaims.email"}""";
    private static final String GCP = """
            {"region":"us-east5","project":"p"}""";
    private static final String BODY = "{\"model\":\"Claude-X\",\"max_tokens\":5,\"messages\":[]}";
    private static final String MESSAGES = "/anthropic/v1/messages";

    @RegisterExtension
    final RoutesFixture fx = new RoutesFixture();

    @BeforeEach
    void start() {
        fx.coreAtMock();
        fx.mock()
                .reply("/projects/", 200, Map.of("Content-Type", "application/json"), "{\"id\":\"msg_1\"}")
                .on(
                        "/v1/user/info",
                        r -> r.response()
                                .end(
                                        "{\"roles\":[],\"project\":\"Acme\",\"userClaims\":{\"email\":\"Jane.Doe@example.com\"}}"));
    }

    private Routes vertex(String labels) {
        var settings = new HashMap<>(Map.of(
                "ANTHROPIC_VERTEX_BASE_URL",
                fx.mock().url(),
                "ANTHROPIC_BASE_URL",
                fx.mock().url()));
        if (labels != null) {
            settings.put("GCP_LABELS", labels);
        }
        var config = Config.from(settings);
        return Routes.of(new AnthropicRoutes(
                "/compat/vertexai",
                AnthropicTargets.vertexai(config, GcpLabels.of(config, new DialApi(fx.vertx()))),
                new UpstreamClient(fx.vertx(), config.proxies(), config.vertexai()),
                new AzureAd((scope, aborted) -> Future.failedFuture("no Azure"), "s"),
                aborted -> Future.succeededFuture("tok"),
                RoutesFixture.CLOCK));
    }

    private String labelsSent() {
        var calls = fx.mock().seen("/projects/");
        assertEquals(1, calls.size());
        var header = calls.get(0).headers().get(GcpLabels.HEADER);
        return header == null ? null : new String(Base64.getDecoder().decode(header), StandardCharsets.UTF_8);
    }

    @Test
    void generationCarriesTheLabelsAsBase64Json() throws Exception {
        fx.post(vertex(LABELS), MESSAGES, BODY, "X-Upstream-Extra-Data", GCP, "Api-Key", "ka");

        assertEquals(
                """
                {"application":"claude-x","project":"acme","employee":"jane_doe_at_example_com"}""",
                labelsSent());
        assertEquals(1, fx.mock().seen("/v1/user/info").size());
    }

    @Test
    void modelOnlyLabelsNeedNoUserInfo() throws Exception {
        fx.post(vertex("{\"application\":\"Vertex.modelId\"}"), MESSAGES, BODY, "X-Upstream-Extra-Data", GCP);

        assertEquals("{\"application\":\"claude-x\"}", labelsSent());
        assertEquals(0, fx.mock().seen("/v1/user/info").size());
    }

    @Test
    void countTokensCarriesTheLabelsToo() throws Exception {
        fx.post(vertex(LABELS), MESSAGES + "/count_tokens", BODY, "X-Upstream-Extra-Data", GCP, "Api-Key", "ka");

        assertEquals(
                """
                {"application":"claude-x","project":"acme","employee":"jane_doe_at_example_com"}""",
                labelsSent());
    }

    @Test
    void failedUserInfoLosesOnlyItsLabels() throws Exception {
        fx.mock().reply("/v1/user/info", 500, Map.of(), "{}");
        fx.post(vertex(LABELS), MESSAGES, BODY, "X-Upstream-Extra-Data", GCP, "Api-Key", "ka");

        assertEquals("{\"application\":\"claude-x\"}", labelsSent());
    }

    @Test
    void missingApiKeyLosesOnlyUserInfoLabels() throws Exception {
        fx.post(vertex(LABELS), MESSAGES, BODY, "X-Upstream-Extra-Data", GCP);

        assertEquals("{\"application\":\"claude-x\"}", labelsSent());
        assertEquals(0, fx.mock().seen("/v1/user/info").size());
    }

    @Test
    void emptyApiKeyFailsNoRequest() throws Exception {
        var response = fx.post(vertex(LABELS), MESSAGES, BODY, "X-Upstream-Extra-Data", GCP, "Api-Key", "");

        assertEquals(200, response.status());
        assertEquals("{\"application\":\"claude-x\"}", labelsSent());
    }

    @Test
    void upstreamWithKeyIsNotLabelled() throws Exception {
        fx.mock().reply("/v1/messages", 200, Map.of("Content-Type", "application/json"), "{}");
        fx.post(vertex(LABELS), MESSAGES, BODY, "X-Upstream-Key", "k", "Api-Key", "ka");

        assertNull(fx.mock().last().headers().get(GcpLabels.HEADER));
        assertEquals(0, fx.mock().seen("/v1/user/info").size());
    }

    @Test
    void withoutTheSettingNoLabelsAreSent() throws Exception {
        fx.post(
                vertex(null),
                MESSAGES,
                BODY,
                "X-Upstream-Extra-Data",
                GCP,
                GcpLabels.HEADER,
                "client",
                "Api-Key",
                "ka");

        assertNull(labelsSent(), "the client's own header is not forwarded either");
    }
}
