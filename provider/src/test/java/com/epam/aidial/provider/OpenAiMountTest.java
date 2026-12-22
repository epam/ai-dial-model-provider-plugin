package com.epam.aidial.provider;

import static com.epam.aidial.provider.testing.RoutesFixture.read;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.credentials.AwsCredentials;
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
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

/** The openai mount as DIAL Core reaches it: the Decisions route is beside the Messages and Responses routes. */
class OpenAiMountTest {

    @RegisterExtension
    final RoutesFixture fx = new RoutesFixture();

    private Handler mount;

    @BeforeEach
    void mount() {
        var config = Config.from(Map.of());
        var aws = new AwsCredentials(
                fx.vertx(), config, () -> StaticCredentialsProvider.create(AwsBasicCredentials.create("AKID", "s")));
        mount = ModelProviders.openaiMount(
                fx.vertx(),
                config,
                "/compat/openai",
                new UpstreamClient(fx.vertx(), config.proxies(), config.openai()),
                new AzureAd((scope, aborted) -> Future.succeededFuture("aad"), "scope"),
                aborted -> Future.succeededFuture("gcp"),
                aws,
                new DialApi(fx.vertx()),
                RoutesFixture.CLOCK);
    }

    private AdapterRequest post(String path, String endpoint) {
        return Requests.of(
                HttpMethod.POST,
                path,
                null,
                MultiMap.caseInsensitiveMultiMap()
                        .add("X-Upstream-Endpoint", endpoint)
                        .add("X-Upstream-Key", "k"),
                Buffer.buffer("{\"model\":\"m\",\"input\":\"hi\"}"),
                Promise.<Void>promise().future());
    }

    @Test
    void servesDecisionsAtTheirEndpoint() throws Exception {
        fx.mock().reply("/v1/decisions", 200, Map.of("Content-Type", "application/json"), "{\"id\":\"dec_1\"}");

        var answer = MockUpstream.await(
                mount.handle(post("/openai/v1/decisions", fx.mock().url() + "/v1/decisions")));

        assertEquals(200, answer.status());
        assertEquals("{\"id\":\"dec_1\"}", read(answer));
    }

    @Test
    void servesSystemOneAtItsEndpoint() throws Exception {
        fx.mock().reply("/v1/systemone", 200, Map.of("Content-Type", "application/json"), "{\"answers\":{}}");

        var answer = MockUpstream.await(
                mount.handle(post("/typesafe/v1/systemone", fx.mock().url() + "/v1/systemone")));

        assertEquals(200, answer.status());
        assertEquals("{\"answers\":{}}", read(answer));
    }

    @Test
    void stillServesResponsesAtTheirs() throws Exception {
        fx.mock().reply("/v1/responses", 200, Map.of("Content-Type", "application/json"), "{\"id\":\"resp_1\"}");

        var answer = MockUpstream.await(
                mount.handle(post("/openai/v1/responses", fx.mock().url() + "/v1/responses")));

        assertEquals(200, answer.status());
        assertEquals("{\"id\":\"resp_1\"}", read(answer));
    }

    @Test
    void leavesTheOtherMethodsOfTheDecisionsPathToItsRoute() throws Exception {
        var request = post("/openai/v1/decisions", fx.mock().url() + "/v1/decisions");
        var get = new AdapterRequest(
                HttpMethod.GET,
                request.path(),
                null,
                request.headers(),
                Buffer.buffer(),
                request.aborted(),
                request.core());

        assertEquals(405, MockUpstream.await(mount.handle(get)).status());
    }

    @Test
    void unroutedPathIsNotFound() throws Exception {
        assertEquals(
                404,
                MockUpstream.await(
                                mount.handle(post("/openai/decisions", fx.mock().url() + "/v1/decisions")))
                        .status());
    }
}
