package com.epam.aidial.provider;

import com.epam.aidial.provider.anthropic.AnthropicRoutes;
import com.epam.aidial.provider.anthropic.AnthropicTargets;
import com.epam.aidial.provider.api.ConfigException;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.api.InterfaceType;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.DialApi;
import com.epam.aidial.provider.core.HttpServerShim;
import com.epam.aidial.provider.core.MountRouter;
import com.epam.aidial.provider.core.Routes;
import com.epam.aidial.provider.credentials.AwsCredentials;
import com.epam.aidial.provider.credentials.AwsSessionTags;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.credentials.AzureTokens;
import com.epam.aidial.provider.credentials.GcpLabels;
import com.epam.aidial.provider.credentials.GoogleTokenSource;
import com.epam.aidial.provider.credentials.GoogleTokens;
import com.epam.aidial.provider.openai.OpenAiDefinedApis;
import com.epam.aidial.provider.openai.OpenAiTargets;
import com.epam.aidial.provider.openai.ResponsesRoutes;
import com.epam.aidial.provider.translation.ApiDispatch;
import com.epam.aidial.provider.translation.CoreHandler;
import com.epam.aidial.provider.translation.DialCoreHttp;
import com.epam.aidial.provider.translation.MessagesOverResponses;
import com.epam.aidial.provider.translation.ResponsesOverMessages;
import com.epam.aidial.provider.upstream.Limits;
import com.epam.aidial.provider.upstream.Proxies;
import com.epam.aidial.provider.upstream.UpstreamClient;
import com.epam.aidial.provider.vertexai.VertexAiDefinedApis;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

public final class ModelProviders {

    private ModelProviders() {}

    /**
     * The user info of a session tag or a GCP label is fetched through the core of each request (see {@link DialApi}),
     * so no DIAL_URL is needed here: a plugin's core is its host. Without a core that reaches DIAL Core, no tag or
     * label takes its value from the user info.
     */
    public static MountRouter createModelProvider(Vertx vertx, Config config) {
        var azure = new AzureAd(new AzureTokens(vertx), config.azureOpenAiScope());
        var google = new GoogleTokens(vertx, config);
        var now = Clock.systemUTC();

        var dial = new DialApi(vertx);
        var aws = new AwsCredentials(vertx, config);

        Proxies proxies = config.proxies();
        var openaiClient = new UpstreamClient(vertx, proxies, config.openai());
        var vertexaiClient = new UpstreamClient(vertx, proxies, config.vertexai());
        var bedrockClient = new UpstreamClient(vertx, proxies, config.bedrock());

        Handler openai = openaiMount(vertx, config, "/compat/openai", openaiClient, azure, google, aws, dial, now);
        Handler vertexai = vertexaiMount(config, "/compat/vertexai", vertexaiClient, azure, google, dial, now);
        Handler bedrock = bedrockMount(config, "/compat/bedrock", bedrockClient, azure, google, aws, dial, now);

        List<UpstreamClient> clients = List.of(openaiClient, vertexaiClient, bedrockClient);
        return new MountRouter(
                Map.of(
                        "/compat/openai",
                        openai,
                        "/compat/vertexai",
                        vertexai,
                        "/compat/bedrock",
                        bedrock,
                        MESSAGES_TO_RESPONSES_PREFIX,
                        MessagesOverResponses.withCoreUpstream(CoreHandler::handle),
                        RESPONSES_TO_MESSAGES_PREFIX,
                        ResponsesOverMessages.withCoreUpstream(CoreHandler::handle, now, OptionalInt.empty())),
                () -> close(vertx, clients, aws));
    }

    public static MountRouter createMessagesTranslator() {
        return new MountRouter(
                Map.of(MESSAGES_TO_RESPONSES_PREFIX, MessagesOverResponses.withCoreUpstream(CoreHandler::handle)));
    }

    public static MountRouter createResponsesTranslator(int maxOutputTokens) {
        return new MountRouter(Map.of(
                RESPONSES_TO_MESSAGES_PREFIX,
                ResponsesOverMessages.withCoreUpstream(
                        CoreHandler::handle, Clock.systemUTC(), OptionalInt.of(maxOutputTokens))));
    }

    /**
     * The standalone service: the user info of a session tag or a GCP label comes from DIAL Core over HTTP, so DIAL_URL
     * is required then.
     *
     * @throws ConfigException when AWS_SESSION_TAGS or GCP_LABELS has a UserInfo source and DIAL_URL is unset
     */
    public static MountRouter standalone(Vertx vertx, Config config) {
        if (config.dialUrl() == null && AwsSessionTags.usesUserInfo(config)) {
            throw new ConfigException("DIAL_URL", "DIAL_URL must be set when AWS_SESSION_TAGS has a UserInfo source");
        }
        if (config.dialUrl() == null && GcpLabels.usesUserInfo(config)) {
            throw new ConfigException("DIAL_URL", "DIAL_URL must be set when GCP_LABELS has a UserInfo source");
        }
        return createModelProvider(vertx, config);
    }

    public static HttpServerShim server(Vertx vertx, Config config) {
        MountRouter router = standalone(vertx, config);
        var dialCoreClient = new UpstreamClient(vertx, config.proxies(), Limits.uncapped(Duration.ofMinutes(10)));
        return new HttpServerShim(router, new DialCoreHttp(dialCoreClient, config.dialUrl()));
    }

    public static final String MESSAGES_TO_RESPONSES_PREFIX = "/" + InterfaceType.OPENAI_RESPONSES.value();
    public static final String RESPONSES_TO_MESSAGES_PREFIX = "/" + InterfaceType.ANTHROPIC_MESSAGES.value();

    public static Handler openaiMount(
            Vertx vertx,
            Config config,
            String prefix,
            UpstreamClient client,
            AzureAd azure,
            GoogleTokenSource google,
            AwsCredentials aws,
            DialApi dial,
            Clock now) {
        var responses = new ResponsesRoutes(
                vertx, config, prefix, OpenAiTargets.openai(config), client, azure, google, aws, dial, now);
        var anthropic = new AnthropicRoutes(prefix, AnthropicTargets.openai(), client, azure, google, now);
        Handler messagesAndResponses = ApiDispatch.byEndpoint(
                Routes.of(anthropic),
                Routes.of(responses),
                MessagesOverResponses.withOwnUpstream(responses::handle),
                ResponsesOverMessages.withOwnUpstream(anthropic::handle, now));
        var definedApis = OpenAiDefinedApis.routes(prefix, config, client, azure, now);
        return request -> (definedApis.handles(request.path()) ? definedApis : messagesAndResponses).handle(request);
    }

    public static Handler vertexaiMount(
            Config config,
            String prefix,
            UpstreamClient client,
            AzureAd azure,
            GoogleTokenSource google,
            DialApi dial,
            Clock now) {
        var resolver = AnthropicTargets.vertexai(config, GcpLabels.of(config, dial));
        Handler messagesAndResponses = anthropicMount(prefix, resolver, client, azure, google, now);
        var definedApis = VertexAiDefinedApis.routes(prefix, config, client, google, now);
        return request -> (definedApis.handles(request.path()) ? definedApis : messagesAndResponses).handle(request);
    }

    public static Handler bedrockMount(
            Config config,
            String prefix,
            UpstreamClient client,
            AzureAd azure,
            GoogleTokenSource google,
            AwsCredentials aws,
            DialApi dial,
            Clock now) {
        var resolver = AnthropicTargets.bedrock(config, aws, AwsSessionTags.of(config, dial));
        return anthropicMount(prefix, resolver, client, azure, google, now);
    }

    private static Handler anthropicMount(
            String prefix,
            AnthropicTargets.Resolver target,
            UpstreamClient client,
            AzureAd azure,
            GoogleTokenSource google,
            Clock now) {
        var anthropic = new AnthropicRoutes(prefix, target, client, azure, google, now);
        return ApiDispatch.messagesUpstream(
                Routes.of(anthropic), ResponsesOverMessages.withOwnUpstream(anthropic::handle, now));
    }

    private static Future<Void> close(Vertx vertx, List<UpstreamClient> clients, AwsCredentials aws) {
        List<Future<?>> closing = new ArrayList<>();
        clients.forEach(client -> closing.add(client.close()));
        closing.add(vertx.executeBlocking(() -> {
            aws.close();
            return null;
        }));
        return Future.join(closing).mapEmpty();
    }
}
