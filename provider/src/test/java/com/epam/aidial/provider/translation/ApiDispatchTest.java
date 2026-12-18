package com.epam.aidial.provider.translation;

import static com.epam.aidial.provider.testing.MockUpstream.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.testing.Requests;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ApiDispatchTest {

    private static final String MESSAGES_UPSTREAM = "https://h/anthropic/v1/messages";
    private static final String RESPONSES_UPSTREAM = "https://h/openai/v1/responses";

    private static final List<String> MESSAGES_PATHS =
            List.of("/anthropic/v1/messages", "/anthropic/v1/messages/count_tokens");
    private static final List<String> RESPONSES_PATHS = List.of(
            "/openai/v1/responses",
            "/openai/responses",
            "/openai/v1/responses/input_tokens",
            "/openai/v1/responses/resp_1",
            "/openai/v1/responses/resp_1/cancel");

    private static Handler named(String name) {
        return request -> Future.succeededFuture(AdapterResponse.json(200, name));
    }

    private static final ApiDispatch BY_ENDPOINT = ApiDispatch.byEndpoint(
            named("messages"), named("responses"), named("messagesOverResponses"), named("responsesOverMessages"));

    private static final ApiDispatch MESSAGES_ONLY =
            ApiDispatch.messagesUpstream(named("messages"), named("responsesOverMessages"));

    private static String send(ApiDispatch dispatch, String path, @Nullable String endpoint) throws Exception {
        return send(dispatch, path, endpoint, null);
    }

    private static String send(ApiDispatch dispatch, String path, @Nullable String endpoint, @Nullable String extraData)
            throws Exception {
        var headers = MultiMap.caseInsensitiveMultiMap();
        if (endpoint != null) {
            headers.add("X-Upstream-Endpoint", endpoint);
        }
        if (extraData != null) {
            headers.add("X-Upstream-Extra-Data", extraData);
        }
        AdapterResponse response = await(dispatch.handle(Requests.of(
                HttpMethod.POST,
                path,
                null,
                headers,
                Buffer.buffer("{}"),
                Promise.<Void>promise().future())));
        return ((Body.Bytes) response.body()).buffer().toString();
    }

    static Stream<String> messagesPaths() {
        return MESSAGES_PATHS.stream();
    }

    static Stream<String> responsesPaths() {
        return RESPONSES_PATHS.stream();
    }

    @ParameterizedTest
    @MethodSource("messagesPaths")
    void messagesRequestIsServedByTheRoutesOrTranslatedByTheUpstreamsApi(String path) throws Exception {
        assertEquals("messages", send(BY_ENDPOINT, path, MESSAGES_UPSTREAM));
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, path, RESPONSES_UPSTREAM));
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, path, "https://h/openai/responses"));
    }

    @ParameterizedTest
    @MethodSource("responsesPaths")
    void responsesRequestIsServedByTheRoutesOrTranslatedByTheUpstreamsApi(String path) throws Exception {
        assertEquals("responses", send(BY_ENDPOINT, path, RESPONSES_UPSTREAM));
        assertEquals("responsesOverMessages", send(BY_ENDPOINT, path, MESSAGES_UPSTREAM));
    }

    @ParameterizedTest
    @MethodSource("messagesPaths")
    void anEndpointThatSaysNoApiIsLeftToTheMessagesRoutes(String path) throws Exception {
        for (String endpoint :
                new String[] {null, "", "https://h/messages", "https://h/v1/messages/responses", "https://h/responses-x"
                }) {
            assertEquals("messages", send(BY_ENDPOINT, path, endpoint), String.valueOf(endpoint));
        }
    }

    @ParameterizedTest
    @MethodSource("responsesPaths")
    void anEndpointThatSaysNoApiIsLeftToTheResponsesRoutes(String path) throws Exception {
        for (String endpoint :
                new String[] {null, "", "https://h/anything", "https://h/responses-x", "https://h/v1/messages/responses"
                }) {
            assertEquals("responses", send(BY_ENDPOINT, path, endpoint), String.valueOf(endpoint));
        }
    }

    @Test
    void endpointWithTheOperationsOfResponseAfterResponsesIsResponsesApi() throws Exception {
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, "/anthropic/v1/messages", "https://h/responses/x"));
    }

    @Test
    void pathOfNeitherApiIsLeftToTheMessagesRoutes() throws Exception {
        for (String path : new String[] {"/chat/completions", "/openai/models", "/anthropic/v1/messages/responses"}) {
            for (String endpoint : new String[] {null, MESSAGES_UPSTREAM, RESPONSES_UPSTREAM}) {
                assertEquals("messages", send(BY_ENDPOINT, path, endpoint), path + " " + endpoint);
                assertEquals("messages", send(MESSAGES_ONLY, path, endpoint), path + " " + endpoint);
            }
        }
    }

    @Test
    void messagesOnlyUpstreamTranslatesEveryResponsesRequestWhateverItsEndpoint() throws Exception {
        for (var path : RESPONSES_PATHS) {
            for (String endpoint : new String[] {null, "https://bedrock/model/m/invoke", RESPONSES_UPSTREAM}) {
                assertEquals("responsesOverMessages", send(MESSAGES_ONLY, path, endpoint), path + " " + endpoint);
            }
        }
    }

    @Test
    void messagesOnlyUpstreamLeavesMessagesRequestsToTheRoutes() throws Exception {
        for (var path : MESSAGES_PATHS) {
            for (String endpoint : new String[] {null, "https://bedrock/model/m/invoke", RESPONSES_UPSTREAM}) {
                assertEquals("messages", send(MESSAGES_ONLY, path, endpoint), path + " " + endpoint);
            }
        }
    }

    private static final String GCP = "{\"vendor\":\"gcp\",\"region\":\"global\",\"project\":\"p\"}";

    @Test
    void gcpVendorWithoutEndpointIsTheResponsesApi() throws Exception {
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, "/anthropic/v1/messages", null, GCP));
        assertEquals("responses", send(BY_ENDPOINT, "/openai/v1/responses", null, GCP));
    }

    private static final String AWS = "{\"vendor\":\"aws\",\"region\":\"us-east-1\"}";

    @Test
    void awsVendorWithoutEndpointIsTheResponsesApi() throws Exception {
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, "/anthropic/v1/messages", null, AWS));
        assertEquals("responses", send(BY_ENDPOINT, "/openai/v1/responses", null, AWS));
    }

    @Test
    void endpointThatSaysItsApiWinsOverTheAwsVendor() throws Exception {
        assertEquals("messages", send(BY_ENDPOINT, "/anthropic/v1/messages", MESSAGES_UPSTREAM, AWS));
        assertEquals("responsesOverMessages", send(BY_ENDPOINT, "/openai/v1/responses", MESSAGES_UPSTREAM, AWS));
    }

    @Test
    void gcpVendorWithAnEndpointThatSaysNoApiIsTheResponsesApi() throws Exception {
        assertEquals("messagesOverResponses", send(BY_ENDPOINT, "/anthropic/v1/messages", "https://h/anything", GCP));
    }

    @Test
    void endpointThatSaysItsApiWinsOverTheGcpVendor() throws Exception {
        assertEquals("messages", send(BY_ENDPOINT, "/anthropic/v1/messages", MESSAGES_UPSTREAM, GCP));
        assertEquals("responsesOverMessages", send(BY_ENDPOINT, "/openai/v1/responses", MESSAGES_UPSTREAM, GCP));
    }

    @Test
    void extraDataOfNoGcpVendorLeavesTheMessagesRoutesToServeMessagesRequests() throws Exception {
        for (String extraData : new String[] {
            "{}",
            "{\"vendor\":null}",
            "{\"vendor\":\"alibaba-cloud\"}",
            "{\"vendor\":1}",
            "[]",
            "null",
            "{\"vendor\":",
            ""
        }) {
            assertEquals("messages", send(BY_ENDPOINT, "/anthropic/v1/messages", null, extraData), extraData);
        }
    }
}
