package com.epam.aidial.provider.plugin;

import com.epam.aidial.core.plugin.Plugin;
import com.epam.aidial.core.plugin.PluginProvider;
import com.epam.aidial.core.plugin.PluginTarget;
import com.epam.aidial.provider.ModelProviders;
import com.epam.aidial.provider.api.ConfigException;
import com.epam.aidial.provider.api.ConfigException.Source;
import com.epam.aidial.provider.core.Adapter;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.core.Settings;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.vertx.core.Vertx;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The adapters of {@link Adapter}, each below {@code /compat/<adapter>}. A variable an entry's settings
 * leave out comes from DIAL Core's environment, where credentials belong: DIAL Core keeps an entry's settings as
 * written.
 */
public final class ModelProviderPluginProvider implements PluginProvider {

    private final Map<String, String> environment;

    public ModelProviderPluginProvider() {
        this(System.getenv());
    }

    ModelProviderPluginProvider(Map<String, String> environment) {
        this.environment = environment;
    }

    @Override
    public String id() {
        return "model-provider";
    }

    @Override
    public String description() {
        return "Forwards model requests to the LLM APIs of the clouds: Azure OpenAI and OpenAI, Anthropic on Vertex AI"
                + " and on Amazon Bedrock.";
    }

    @Override
    public Set<PluginTarget> targets() {
        return Set.of(PluginTarget.MODEL);
    }

    @Override
    public ObjectNode settingsSchema() {
        return JsonSchema.of(Settings.class);
    }

    @Override
    public List<Problem> validate(ObjectNode node) {
        try {
            Settings.of(node, environment);
            return List.of();
        } catch (ConfigException e) {
            Source source = e.source();
            String message = source == null ? e.getMessage() : e.getMessage() + " (" + source.label() + ")";
            return List.of(new Problem(e.fieldName(), message));
        }
    }

    @Override
    public Plugin create(ObjectNode node, Vertx vertx) {
        var settings = Settings.of(node, environment);
        return new ModelProviderPlugin(
                vertx,
                "/compat/" + settings.adapter().value(),
                ModelProviders.createModelProvider(vertx, Config.from(settings)));
    }
}
