package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.ModelProviders;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.credentials.AwsCredentials;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.testing.http.CasesServer;
import com.epam.aidial.provider.testing.http.HttpTestRunner;
import com.epam.aidial.provider.testing.http.SupportedRoutes;
import com.epam.aidial.provider.testing.http.SupportedRoutes.Runner;
import com.epam.aidial.provider.upstream.UpstreamClient;
import com.fasterxml.jackson.databind.JsonNode;
import io.vertx.core.Future;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.TestFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

/**
 * Runs the cases of {@code responses-over-messages/roundtrip}: a request, and the answer to it, go through both
 * translators and must come out as they went in, but for the differences the cases named {@code lossy: ...} pin.
 *
 * <p>The chain is the one of the request's path. The client speaks Messages ({@code /anthropic/v1/messages}) and the
 * upstream speaks Messages: {@link MessagesOverResponses} calls {@link ResponsesOverMessages}, which calls the
 * Messages route of the openai mount. The client speaks Responses ({@code /openai/v1/responses}) and the upstream
 * speaks Responses: the mirror, ending in the Responses route of the mount.
 *
 * <p>The stub {@code now_seconds} is the clock, as in the suite {@code translate}.
 */
class RoundTripCasesTest {

    private static final String MESSAGES_PATH = "/anthropic/v1/messages";

    private static CasesServer server;
    private static HttpTestRunner runner;

    @BeforeAll
    static void start() throws Exception {
        server = new CasesServer();
        runner = server.runner(RoundTripCasesTest::prepare);
    }

    @AfterAll
    static void stop() throws Exception {
        server.close();
    }

    @TestFactory
    Stream<DynamicContainer> cases() {
        return CasesServer.containers(SupportedRoutes.suites(Runner.ROUNDTRIP), suite -> runner);
    }

    private static Handler prepare(JsonNode setup) {
        var vertx = server.vertx();
        var config = Config.from(CasesServer.env(setup));
        var client = server.own(new UpstreamClient(vertx, config.proxies(), config.openai()), UpstreamClient::close);
        var azure = new AzureAd((scope, aborted) -> Future.failedFuture("no Azure AD in these cases"), "scope");
        var aws = new AwsCredentials(
                vertx, config, () -> StaticCredentialsProvider.create(AwsBasicCredentials.create("AKID", "s")));
        var clock = Clock.fixed(
                Instant.ofEpochSecond(setup.path("stubs").path("now_seconds").asLong()), ZoneOffset.UTC);
        var mount = ModelProviders.openaiMount(
                vertx,
                config,
                "/compat/openai",
                client,
                azure,
                aborted -> Future.failedFuture("no Google token in these cases"),
                aws,
                new DialApi(vertx),
                clock);
        var messages = MessagesOverResponses.withOwnUpstream(
                responses -> ResponsesOverMessages.withOwnUpstream(mount, clock).handle(responses));
        var responses = ResponsesOverMessages.withOwnUpstream(
                messagesRequest -> MessagesOverResponses.withOwnUpstream(mount).handle(messagesRequest), clock);
        return request -> request.path().equals(MESSAGES_PATH) ? messages.handle(request) : responses.handle(request);
    }
}
