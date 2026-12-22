package com.epam.aidial.provider;

import static com.epam.aidial.provider.testing.RoutesFixture.read;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.testing.MockUpstream;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.testing.RoutesFixture;
import com.epam.aidial.provider.upstream.UpstreamClient;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** The vertexai mount as DIAL Core reaches it: the Gemini Decisions route is beside the Messages route. */
class VertexAiMountTest {

    @RegisterExtension
    final RoutesFixture fx = new RoutesFixture();

    private Handler mount;

    @BeforeEach
    void mount() {
        var config = Config.from(Map.of("ANTHROPIC_VERTEX_BASE_URL", fx.mock().url(), "GCP_PROJECT_ID", "p"));
        mount = ModelProviders.vertexaiMount(
                config,
                "/compat/vertexai",
                new UpstreamClient(fx.vertx(), config.proxies(), config.vertexai()),
                new AzureAd((scope, aborted) -> Future.succeededFuture("aad"), "scope"),
                aborted -> Future.succeededFuture("gtok"),
                new DialApi(fx.vertx()),
                RoutesFixture.CLOCK);
    }

    private static AdapterRequest post(String path, String extraData) {
        return Requests.of(
                HttpMethod.POST,
                path,
                null,
                MultiMap.caseInsensitiveMultiMap().add("X-Upstream-Extra-Data", extraData),
                Buffer.buffer("{\"model\":\"m\",\"input\":\"hi\",\"questions\":{}}"),
                Promise.<Void>promise().future());
    }

    @Test
    void servesGeminiDecisionsAtTheirEndpoint() throws Exception {
        fx.mock()
                .reply(
                        "/projects/p/locations/global/decisions",
                        200,
                        Map.of("Content-Type", "application/json"),
                        "{\"answers\":{}}");

        var answer = MockUpstream.await(mount.handle(post("/gemini/v1beta/decisions", "{\"region\":\"global\"}")));

        assertEquals(200, answer.status());
        assertEquals("{\"answers\":{}}", read(answer));
    }

    @Test
    void stillServesMessagesAtTheirs() throws Exception {
        fx.mock()
                .reply(
                        "/projects/p/locations/global/publishers/anthropic/models/m:rawPredict",
                        200,
                        Map.of("Content-Type", "application/json"),
                        "{\"id\":\"msg_1\"}");

        var answer = MockUpstream.await(mount.handle(post("/anthropic/v1/messages", "{\"region\":\"global\"}")));

        assertEquals(200, answer.status());
        assertEquals("{\"id\":\"msg_1\"}", read(answer));
    }

    @Test
    void unroutedPathIsNotFound() throws Exception {
        assertEquals(
                404,
                MockUpstream.await(mount.handle(post("/openai/v1/decisions", "{}")))
                        .status());
    }
}
