package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.credentials.AzureTokenSource;
import com.epam.aidial.provider.credentials.AzureTokens;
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

/**
 * Runs the cases of the suites <code>openai-decisions</code> and <code>openai-system-one</code>, whose request is to
 * a route of a defined API of the openai mount.
 *
 * <p>The stubs: {@code now_seconds}, the clock (the cache expiry); {@code azure_ad_token}, the Azure AD token every
 * call gets (without it, getting one fails with {@code azure_ad_error}, or "no Azure AD in these cases"). A case that
 * needs an Azure host sets {@code http_proxy} to the mock, which then sees the call to that host.
 */
class OpenAiDefinedApisCasesTest {

    private static CasesServer server;
    private static HttpTestRunner runner;

    @BeforeAll
    static void start() throws Exception {
        server = new CasesServer();
        runner = server.runner(OpenAiDefinedApisCasesTest::prepare);
    }

    @AfterAll
    static void stop() throws Exception {
        server.close();
    }

    @TestFactory
    Stream<DynamicContainer> cases() {
        return CasesServer.containers(SupportedRoutes.suites(Runner.DEFINED_APIS), suite -> runner);
    }

    private static Handler prepare(JsonNode setup) {
        JsonNode stubs = setup.path("stubs");
        String token = stubs.path("azure_ad_token").asText(null);
        String tokenError = stubs.path("azure_ad_error").asText("no Azure AD in these cases");
        var config = Config.from(CasesServer.env(setup));
        UpstreamClient client = server.own(
                new UpstreamClient(server.vertx(), config.proxies(), config.openai()), UpstreamClient::close);
        AzureTokenSource azure = (scope, aborted) -> token != null
                ? Future.succeededFuture(token)
                : Future.failedFuture(new AzureTokens.AzureAdException(new IllegalStateException(tokenError)));
        var clock = Clock.fixed(Instant.ofEpochSecond(stubs.path("now_seconds").asLong()), ZoneOffset.UTC);
        return OpenAiDefinedApis.routes("/compat/openai", config, client, new AzureAd(azure, "scope"), clock);
    }
}
