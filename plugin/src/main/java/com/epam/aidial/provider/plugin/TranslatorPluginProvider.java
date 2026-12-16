package com.epam.aidial.provider.plugin;

import com.epam.aidial.core.plugin.Plugin;
import com.epam.aidial.core.plugin.PluginProvider;
import com.epam.aidial.core.plugin.PluginTarget;
import com.epam.aidial.provider.ModelProviders;
import com.epam.aidial.provider.api.ConfigException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.vertx.core.Vertx;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * DIAL Core's translator contract, served in process: the Messages API for a deployment that serves the Responses API,
 * or the Responses API for a deployment that serves the Messages API, which the plugin calls through the host of the
 * request instead of over HTTP. The translator is told by the direction of its settings ({@link TranslatorSettings}).
 */
public final class TranslatorPluginProvider implements PluginProvider {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String id() {
        return "translator";
    }

    @Override
    public String description() {
        return "Translates the Anthropic Messages API to the OpenAI Responses API, or the OpenAI Responses API to the Anthropic Messages API.";
    }

    @Override
    public Set<PluginTarget> targets() {
        return Set.of(PluginTarget.TRANSLATOR);
    }

    @Override
    public ObjectNode settingsSchema() {
        return JsonSchema.of(TranslatorSettings.class);
    }

    @Override
    public List<Problem> validate(ObjectNode node) {
        try {
            settings(node);
            return List.of();
        } catch (JsonProcessingException e) {
            return List.of(refusal(e)
                    .map(config -> new Problem(config.fieldName(), config.messageWithSource()))
                    .orElseGet(() -> new Problem("direction", "the translator's settings are invalid")));
        }
    }

    @Override
    public Plugin create(ObjectNode node, Vertx vertx) {
        TranslatorSettings settings;
        try {
            settings = settings(node);
        } catch (JsonProcessingException e) {
            var refusal = refusal(e);
            if (refusal.isPresent()) {
                throw refusal.get();
            }
            throw new IllegalArgumentException("the translator's settings are invalid", e);
        }
        return switch (settings) {
            case TranslatorSettings.MessagesToResponses ignored ->
                new ModelProviderPlugin(
                        vertx, ModelProviders.MESSAGES_TO_RESPONSES_PREFIX, ModelProviders.createMessagesTranslator());
            case TranslatorSettings.ResponsesToMessages responses ->
                new ModelProviderPlugin(
                        vertx,
                        ModelProviders.RESPONSES_TO_MESSAGES_PREFIX,
                        ModelProviders.createResponsesTranslator(responses.maxOutputTokens()));
        };
    }

    private static Optional<ConfigException> refusal(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConfigException config) {
                return Optional.of(config);
            }
        }
        return Optional.empty();
    }

    private static TranslatorSettings settings(ObjectNode node) throws JsonProcessingException {
        return MAPPER.treeToValue(node, TranslatorSettings.class);
    }
}
