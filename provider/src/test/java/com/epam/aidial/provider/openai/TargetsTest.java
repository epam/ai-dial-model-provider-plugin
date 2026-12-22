package com.epam.aidial.provider.openai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.credentials.Authorizer;
import com.epam.aidial.provider.credentials.AwsCredentials;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.BedrockEndpoint;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

class TargetsTest {

    private static final String MANTLE = "https://bedrock-mantle.us-east-1.api.aws/openai/v1/responses";
    private static final String RUNTIME = "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1/responses";

    private Vertx vertx;

    @BeforeEach
    void start() {
        vertx = Vertx.vertx();
    }

    @AfterEach
    void stop() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private record Upstream(OpenAiTargets.Resolver resolver, UpstreamAuth auth) {}

    private Upstream upstream(String... settings) {
        var s = new HashMap<String, String>();
        for (var i = 0; i < settings.length; i += 2) {
            s.put(settings[i], settings[i + 1]);
        }
        var config = Config.from(s);
        var aws = new AwsCredentials(
                vertx, config, () -> StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDCHAIN", "s")));
        return new Upstream(
                OpenAiTargets.openai(config),
                new UpstreamAuth(
                        config,
                        new AzureAd((scope, aborted) -> Future.succeededFuture("aad"), "scope"),
                        aborted -> Future.succeededFuture("gcp"),
                        aws,
                        null,
                        Clock.systemUTC()));
    }

    private static AdapterRequest request(String query, String... headers) {
        var h = MultiMap.caseInsensitiveMultiMap();
        for (var i = 0; i < headers.length; i += 2) {
            h.add(headers[i], headers[i + 1]);
        }
        return Requests.of(
                HttpMethod.POST,
                "/openai/v1/responses",
                query,
                h,
                Buffer.buffer(),
                Promise.<Void>promise().future());
    }

    private static <T> T await(Future<T> future) throws Exception {
        return future.toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private record Resolved(Target target, MultiMap headers) {}

    private static Resolved resolve(Upstream upstream, AdapterRequest request) throws Exception {
        Target t = upstream.resolver().resolve(request);
        Authorizer authorizer = await(upstream.auth().credentials(request.context(), t, request.headers(), null));
        MultiMap headers = OpenAiHeaders.toUpstream(t, Endpoint.CREATE);
        await(authorizer.authorize(HttpMethod.POST, t.baseUrl(), headers, null));
        return new Resolved(t, headers);
    }

    private static String answerOf(Throwable e) {
        AdapterResponse response = new OpenAiErrors.Failures(0)
                .answer(e, "/p")
                .toCompletionStage()
                .toCompletableFuture()
                .join();
        return response.status() + " "
                + new String(((Body.Bytes) response.body()).buffer().getBytes(), StandardCharsets.UTF_8);
    }

    private static String refusal(Upstream upstream, AdapterRequest request) {
        Throwable e = assertThrows(Exception.class, () -> resolve(upstream, request));
        return answerOf(e instanceof ExecutionException ? e.getCause() : e);
    }

    @Test
    void v1KeyIsBearerToken() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(null, "X-Upstream-Endpoint", "https://api.example.com/v1/responses", "X-Upstream-Key", "k"));
        assertEquals("https://api.example.com/v1", t.target().baseUrl());
        assertFalse(t.target().versioned());
        assertEquals("Bearer k", t.headers().get("Authorization"));
    }

    @Test
    void azureDeploymentKeyIsAnApiKeyAndTheDeploymentIsLeftOut() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        "api-version=a&api-version=b",
                        "X-Upstream-Endpoint",
                        "https://r.openai.azure.com/openai/deployments/d/responses",
                        "X-Upstream-Key",
                        "k"));
        assertEquals("https://r.openai.azure.com/openai", t.target().baseUrl());
        assertTrue(t.target().versioned());
        assertEquals("b", t.target().version());
        assertEquals("k", t.headers().get("Api-Key"));
        assertNull(t.headers().get("Authorization"));
    }

    @Test
    void azureWithoutKeyTakesAnAdToken() throws Exception {
        Resolved t = resolve(
                upstream(),
                request("api-version=a", "X-Upstream-Endpoint", "https://r.openai.azure.com/openai/responses"));
        assertEquals("Bearer aad", t.headers().get("Authorization"));
    }

    @Test
    void headersToProxyAreSentExceptAcceptEncoding() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        "https://api.example.com/v1/responses",
                        "X-Upstream-Key",
                        "k",
                        "X-Upstream-Extra-Data",
                        """
                                {"headers_to_proxy":["x-tenant","Accept-Encoding","x-absent"]}""",
                        "x-tenant",
                        "t1",
                        "Accept-Encoding",
                        "gzip"));
        MultiMap headers = OpenAiHeaders.toUpstream(t.target(), Endpoint.CREATE);
        assertEquals("t1", headers.get("x-tenant"));
        assertNull(headers.get("Accept-Encoding"));
        assertNull(headers.get("x-absent"));
        assertEquals("application/json", headers.get("Content-Type"));
        assertNull(OpenAiHeaders.toUpstream(t.target(), Endpoint.RETRIEVE).get("Content-Type"));
    }

    @Test
    void proxiedAuthorizationIsNotSentAndTheKeyIsTheCredential() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        "https://api.example.com/v1/responses",
                        "X-Upstream-Key",
                        "k",
                        "X-Upstream-Extra-Data",
                        "{\"headers_to_proxy\":[\"Authorization\"]}",
                        "Authorization",
                        "Bearer own"));
        assertEquals("Bearer k", t.headers().get("Authorization"));
    }

    @Test
    void runtimeWithStaticKeysSendsBedrockApiKey() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        RUNTIME,
                        "X-Upstream-Extra-Data",
                        """
                                {"aws_access_key_id":"AKID","aws_secret_access_key":"sec"}"""));
        assertEquals(
                "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1",
                t.target().baseUrl());
        assertEquals("eu-west-1", t.target().bedrock().region());
        assertTrue(t.headers().get("Authorization").startsWith("Bearer bedrock-api-key-"));
    }

    @Test
    void mantleWithoutKeysTakesTheBearerOfTheEnvironment() throws Exception {
        Resolved t = resolve(
                upstream("AWS_BEARER_TOKEN_BEDROCK", "env-bearer"), request(null, "X-Upstream-Endpoint", MANTLE));
        assertEquals(
                "https://bedrock-mantle.us-east-1.api.aws/openai/v1", t.target().baseUrl());
        assertEquals("us-east-1", t.target().bedrock().region());
        assertEquals("Bearer env-bearer", t.headers().get("Authorization"));
    }

    @Test
    void mantleEndpointIsCalledAsGiven() throws Exception {
        assertEquals(
                "https://bedrock-mantle.us-east-1.api.aws/v1",
                resolve(
                                upstream(),
                                request(
                                        null,
                                        "X-Upstream-Endpoint",
                                        "https://bedrock-mantle.us-east-1.api.aws/v1/responses",
                                        "X-Upstream-Key",
                                        "k"))
                        .target()
                        .baseUrl());
        assertEquals(
                "http://bedrock-mantle.us-east-1.api.aws/x/y",
                resolve(
                                upstream(),
                                request(
                                        null,
                                        "X-Upstream-Endpoint",
                                        "http://bedrock-mantle.us-east-1.api.aws/x/y/responses",
                                        "X-Upstream-Key",
                                        "k"))
                        .target()
                        .baseUrl());
    }

    @Test
    void mantleBaseUrlSettingOverridesTheEndpoint() throws Exception {
        Resolved t = resolve(
                upstream("AWS_BEDROCK_BASE_URL", "http://localhost:9/custom/responses/"),
                request(null, "X-Upstream-Endpoint", MANTLE, "X-Upstream-Key", "k"));
        assertEquals("http://localhost:9/custom", t.target().baseUrl());
        assertEquals("us-east-1", t.target().bedrock().region());
    }

    @Test
    void mantleBaseUrlSettingOverridesTheUrlTheAwsVendorBuilds() throws Exception {
        Resolved t = resolve(
                upstream("AWS_BEDROCK_BASE_URL", "http://localhost:9/custom/responses/"),
                aws(AWS.formatted(",\"endpoint\":\"bedrock-mantle\""), "X-Upstream-Key", "k"));
        assertEquals("http://localhost:9/custom", t.target().baseUrl());
        assertEquals("eu-west-1", t.target().bedrock().region());
    }

    @Test
    void mantleBaseUrlSettingIsNotForRuntime() throws Exception {
        Resolved t = resolve(
                upstream("AWS_BEDROCK_BASE_URL", "http://localhost:9/custom"),
                aws(AWS.formatted(",\"endpoint\":\"bedrock-runtime\""), "X-Upstream-Key", "k"));
        assertEquals(
                "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1",
                t.target().baseUrl());
    }

    @Test
    void refusalsAreTheAdaptersAnswers() {
        Upstream upstream = upstream();
        assertEquals(
                """
                        502 {"error":{"message":"X-UPSTREAM-ENDPOINT header is missing in the request.","type":"internal_server_error","code":"502"}}""",
                refusal(upstream, request(null)).strip());
    }

    @Test
    void extraDataTheAdapterRefusesIsA502() {
        var notJson = "X-Upstream-Extra-Data header doesn't contain valid JSON";
        var notObject = "X-Upstream-Extra-Data header doesn't contain the expected JSON object";
        Map.ofEntries(
                        Map.entry("{", notJson),
                        Map.entry("{} x", notJson),
                        Map.entry("", notObject),
                        Map.entry("[]", notObject),
                        Map.entry("null", notObject),
                        Map.entry("{\"headers_to_proxy\":1}", notObject),
                        Map.entry("{\"headers_to_proxy\":[\"a\",2]}", notObject),
                        Map.entry("{\"vendor\":\"x\"}", notObject),
                        Map.entry("{\"aws_session_token\":true}", notObject),
                        Map.entry("{\"aws_secret_access_key\":5}", notObject))
                .forEach((raw, message) -> assertEquals(
                        "502 {\"error\":{\"message\":\"" + message
                                + "\",\"type\":\"internal_server_error\",\"code\":\"502\"}}",
                        refusal(
                                        upstream(),
                                        request(
                                                null,
                                                "X-Upstream-Endpoint",
                                                "https://api.example.com/v1/responses",
                                                "X-Upstream-Extra-Data",
                                                raw))
                                .strip(),
                        raw));
    }

    @Test
    void extraDataTakesNullMembersAsAbsent() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        "https://api.example.com/v1/responses",
                        "X-Upstream-Key",
                        "k",
                        "X-Upstream-Extra-Data",
                        """
                                {"vendor":null,"aws_access_key_id":null,"headers_to_proxy":[],"unknown":1}"""));
        assertNull(t.target().extra().vendor());
        assertEquals("", t.target().extra().aws().accessKeyId(), "a null is the empty string");
    }

    private static final String GCP = "{\"vendor\":\"gcp\",\"region\":\"%s\",\"project\":\"p1\"}";

    private static AdapterRequest gcp(String extraData) {
        return request(null, "X-Upstream-Extra-Data", extraData);
    }

    @Test
    void gcpVendorWithoutEndpointBuildsTheGlobalUrlAndTakesGoogleToken() throws Exception {
        Resolved t = resolve(upstream(), gcp(GCP.formatted("global")));
        assertEquals(
                "https://aiplatform.googleapis.com/v1/projects/p1/locations/global/publishers/openai/v1",
                t.target().baseUrl());
        assertFalse(t.target().versioned());
        assertEquals("Bearer gcp", t.headers().get("Authorization"));
    }

    @Test
    void gcpVendorWithoutEndpointBuildsTheRegionalUrl() throws Exception {
        assertEquals(
                "https://aiplatform.us.rep.googleapis.com/v1/projects/p1/locations/us/publishers/openai/v1",
                resolve(upstream(), gcp(GCP.formatted("us"))).target().baseUrl());
        assertEquals(
                "https://europe-west4-aiplatform.googleapis.com/v1/projects/p1/locations/europe-west4"
                        + "/publishers/openai/v1",
                resolve(upstream(), gcp(GCP.formatted("europe-west4"))).target().baseUrl());
    }

    @Test
    void gcpVendorFallsBackToTheSettingsForRegionAndProjectLeftOut() throws Exception {
        var settings = new String[] {"GCP_DEFAULT_REGION", "us", "GCP_PROJECT_ID", "p-settings"};
        assertEquals(
                "https://aiplatform.us.rep.googleapis.com/v1/projects/p-settings/locations/us/publishers/openai/v1",
                resolve(upstream(settings), gcp("{\"vendor\":\"gcp\"}"))
                        .target()
                        .baseUrl());
        assertEquals(
                "https://aiplatform.googleapis.com/v1/projects/p-settings/locations/global/publishers/openai/v1",
                resolve(upstream(settings), gcp("{\"vendor\":\"gcp\",\"region\":\"global\",\"project\":\"\"}"))
                        .target()
                        .baseUrl());
    }

    @Test
    void gcpVendorWithNoRegionAnywhereIsMisconfigured() {
        assertEquals(
                "500 {\"error\":{\"message\":\"no region in X-Upstream-Extra-Data or GCP_DEFAULT_REGION\","
                        + "\"type\":\"internal_server_error\",\"code\":\"500\"}}",
                refusal(upstream(), gcp("{\"vendor\":\"gcp\",\"project\":\"p1\"}"))
                        .strip());
    }

    @Test
    void gcpVendorWithRegionThatIsNoRegionIsRefused() {
        for (var region : new String[] {"us.evil.com", "evil.com/x", "us@evil.com", "US-CENTRAL1"}) {
            assertEquals(
                    "502 {\"error\":{\"message\":\"X-Upstream-Extra-Data header has a region that is no Vertex AI"
                            + " region\",\"type\":\"internal_server_error\",\"code\":\"502\"}}",
                    refusal(upstream(), gcp(GCP.formatted(region))).strip(),
                    region);
        }
    }

    @Test
    void regionOfAnotherVendorIsNotChecked() throws Exception {
        var t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        "https://api.example.com/v1/responses",
                        "X-Upstream-Key",
                        "k",
                        "X-Upstream-Extra-Data",
                        "{\"vendor\":\"alibaba-cloud\",\"region\":\"cn.hangzhou\"}"));
        assertEquals("https://api.example.com/v1", t.target().baseUrl());
    }

    @Test
    void gcpVendorWithNoProjectAnywhereIsMisconfigured() {
        assertEquals(
                "500 {\"error\":{\"message\":\"no project in X-Upstream-Extra-Data or GCP_PROJECT_ID\","
                        + "\"type\":\"internal_server_error\",\"code\":\"500\"}}",
                refusal(upstream(), gcp("{\"vendor\":\"gcp\",\"region\":\"us\"}"))
                        .strip());
    }

    @Test
    void endpointWithoutGcpVendorIsStillMissing() {
        var missing = "502 {\"error\":{\"message\":\"X-UPSTREAM-ENDPOINT header is missing in the request.\","
                + "\"type\":\"internal_server_error\",\"code\":\"502\"}}";
        assertEquals(missing, refusal(upstream(), request(null)).strip());
        assertEquals(
                missing,
                refusal(upstream(), gcp("{\"vendor\":\"alibaba-cloud\"}")).strip());
    }

    @Test
    void gcpVendorWithEndpointKeepsItAndTakesGoogleTokenWithoutKey() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(
                        null,
                        "X-Upstream-Endpoint",
                        "https://gateway.example.com/openai/v1/responses",
                        "X-Upstream-Extra-Data",
                        "{\"vendor\":\"gcp\"}"));
        assertEquals("https://gateway.example.com/openai/v1", t.target().baseUrl());
        assertFalse(t.target().versioned(), "a GCP endpoint is no Azure one, whatever its path");
        assertEquals("Bearer gcp", t.headers().get("Authorization"));
    }

    @Test
    void gcpVendorWithKeyTakesItAsTheBearerToken() throws Exception {
        Resolved t = resolve(
                upstream(),
                request(null, "X-Upstream-Key", "own-token", "X-Upstream-Extra-Data", GCP.formatted("global")));
        assertEquals("Bearer own-token", t.headers().get("Authorization"));
    }

    private static final String AWS = "{\"vendor\":\"aws\",\"region\":\"eu-west-1\"%s}";

    private static AdapterRequest aws(String extraData, String... headers) {
        var all = new String[headers.length + 2];
        System.arraycopy(headers, 0, all, 0, headers.length);
        all[headers.length] = "X-Upstream-Extra-Data";
        all[headers.length + 1] = extraData;
        return request(null, all);
    }

    @Test
    void awsVendorWithoutEndpointBuildsTheRuntimeUrlByDefault() throws Exception {
        Resolved t = resolve(upstream(), aws(AWS.formatted("")));
        assertEquals(
                "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1",
                t.target().baseUrl());
        assertEquals(BedrockEndpoint.BEDROCK_RUNTIME, t.target().bedrock().endpoint());
        assertEquals("eu-west-1", t.target().bedrock().region());
        assertFalse(t.target().versioned());
    }

    @Test
    void awsVendorEndpointOfTheExtraDataSelectsMantle() throws Exception {
        Resolved t = resolve(
                upstream("AWS_BEARER_TOKEN_BEDROCK", "env-bearer"),
                aws(AWS.formatted(",\"endpoint\":\"bedrock-mantle\"")));
        assertEquals(
                "https://bedrock-mantle.eu-west-1.api.aws/openai/v1", t.target().baseUrl());
        assertEquals(BedrockEndpoint.BEDROCK_MANTLE, t.target().bedrock().endpoint());
        assertEquals("Bearer env-bearer", t.headers().get("Authorization"));
    }

    @Test
    void awsVendorTakesTheEndpointOfTheSettingsWhenTheExtraDataHasNone() throws Exception {
        var settings = new String[] {"AWS_DEFAULT_ENDPOINT", "bedrock-mantle"};
        assertEquals(
                BedrockEndpoint.BEDROCK_MANTLE,
                resolve(upstream(settings), aws(AWS.formatted(""), "X-Upstream-Key", "k"))
                        .target()
                        .bedrock()
                        .endpoint());
        assertEquals(
                BedrockEndpoint.BEDROCK_RUNTIME,
                resolve(
                                upstream(settings),
                                aws(AWS.formatted(",\"endpoint\":\"bedrock-runtime\""), "X-Upstream-Key", "k"))
                        .target()
                        .bedrock()
                        .endpoint());
    }

    @Test
    void awsVendorFallsBackToTheSettingsForTheRegionLeftOut() throws Exception {
        Resolved t = resolve(upstream("AWS_DEFAULT_REGION", "us-west-2"), aws("{\"vendor\":\"aws\",\"region\":\"\"}"));
        assertEquals(
                "https://bedrock-runtime.us-west-2.amazonaws.com/openai/v1",
                t.target().baseUrl());
    }

    @Test
    void awsVendorWithNoRegionAnywhereIsMisconfigured() {
        assertEquals(
                "500 {\"error\":{\"message\":\"no region in X-Upstream-Extra-Data or AWS_DEFAULT_REGION\","
                        + "\"type\":\"internal_server_error\",\"code\":\"500\"}}",
                refusal(upstream(), aws("{\"vendor\":\"aws\"}")).strip());
    }

    @Test
    void awsVendorWithEndpointOfTheExtraDataThatIsNoEndpointIsRefused() {
        assertEquals(
                "502 {\"error\":{\"message\":\"X-Upstream-Extra-Data header doesn't contain the expected JSON object\","
                        + "\"type\":\"internal_server_error\",\"code\":\"502\"}}",
                refusal(upstream(), aws(AWS.formatted(",\"endpoint\":\"foobar\"")))
                        .strip());
    }

    @Test
    void awsVendorWithRegionThatIsNoRegionIsRefused() {
        for (var region : new String[] {"us.evil.com", "evil.com/x", "us@evil.com", "US-EAST-1"}) {
            assertEquals(
                    "502 {\"error\":{\"message\":\"X-Upstream-Extra-Data header has a region that is no AWS"
                            + " region\",\"type\":\"internal_server_error\",\"code\":\"502\"}}",
                    refusal(upstream(), aws("{\"vendor\":\"aws\",\"region\":\"" + region + "\"}"))
                            .strip(),
                    region);
        }
    }

    @Test
    void awsVendorWithAnEndpointKeepsItAndStaticKeysMakeTheBedrockKey() throws Exception {
        Resolved t = resolve(
                upstream(),
                aws(
                        "{\"vendor\":\"aws\",\"aws_access_key_id\":\"AKID\",\"aws_secret_access_key\":\"sec\"}",
                        "X-Upstream-Endpoint",
                        RUNTIME));
        assertEquals(
                "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1",
                t.target().baseUrl());
        assertTrue(t.headers().get("Authorization").startsWith("Bearer bedrock-api-key-"));
    }
}
