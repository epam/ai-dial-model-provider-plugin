package com.epam.aidial.provider.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.core.plugin.PluginTarget;
import com.epam.aidial.provider.core.Adapter;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProviderSchemasTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderPluginProvider modelProviderPlugin = new ModelProviderPluginProvider();
    private final TranslatorPluginProvider translatorPlugin = new TranslatorPluginProvider();
    private final ObjectNode modelProvider = modelProviderPlugin.settingsSchema();
    private final ObjectNode translator = translatorPlugin.settingsSchema();

    private static List<String> errors(ObjectNode settingsSchema, String settings) throws Exception {
        Schema schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7)
                .getSchema(MAPPER.writeValueAsString(settingsSchema));
        return schema.validate(MAPPER.readTree(settings)).stream()
                .map(error -> error.getInstanceLocation() + ": " + error.getMessage())
                .toList();
    }

    @Test
    void providersDescribeThemselves() {
        assertEquals("model-provider", modelProviderPlugin.id());
        assertEquals("translator", translatorPlugin.id());
        assertEquals(Set.of(PluginTarget.MODEL), modelProviderPlugin.targets());
        assertEquals(Set.of(PluginTarget.TRANSLATOR), translatorPlugin.targets());
    }

    @Test
    void schemasAreSelfContainedDraft07() {
        for (ObjectNode schema : List.of(modelProvider, translator)) {
            assertEquals(
                    "http://json-schema.org/draft-07/schema#",
                    schema.get("$schema").asText());
            assertFalse(schema.toString().contains("$ref"));
        }
    }

    @Test
    void everyVariableIsDescribed() {
        JsonNode properties = modelProvider.get("properties");
        assertEquals(37, properties.size());
        properties.forEach(property -> assertTrue(property.hasNonNull("description"), property.toString()));
    }

    @Test
    void adaptersAreTheOnesThereAre() {
        JsonNode adapter = modelProvider.get("properties").get("adapter");
        assertEquals(
                Set.of("openai", "vertexai", "bedrock"),
                MAPPER.convertValue(adapter.get("enum"), new TypeReference<Set<String>>() {}));
    }

    @Test
    void modelProviderEntryNamesAnAdapter() throws Exception {
        for (Adapter each : Adapter.values()) {
            String adapter = each.value();
            assertEquals(List.of(), errors(modelProvider, "{\"adapter\": \"%s\"}".formatted(adapter)), adapter);
        }
        assertEquals(List.of(": required property 'adapter' not found"), errors(modelProvider, "{}"));
        assertEquals(
                List.of("/adapter: does not have a value in the enumeration [\"openai\", \"vertexai\", \"bedrock\"]"),
                errors(modelProvider, "{\"adapter\": \"nope\"}"));
        var enumeration = "/adapter: does not have a value in the enumeration [\"openai\", \"vertexai\", \"bedrock\"]";
        assertEquals(
                List.of("/adapter: integer found, string expected", enumeration),
                errors(modelProvider, "{\"adapter\": 1}"));
        assertEquals(
                List.of("/adapter: null found, string expected", enumeration),
                errors(modelProvider, "{\"adapter\": null}"));
    }

    @Test
    void everySettingHasOneTypeAndNoOtherSettingIsAccepted() {
        assertEquals(false, modelProvider.get("additionalProperties").asBoolean(true));
        JsonNode properties = modelProvider.get("properties");
        properties.forEach(property -> assertTrue(property.get("type").isTextual(), property.toString()));
        assertEquals(
                "integer", properties.get("HTTP_MAX_CONNECTIONS").get("type").asText());
        assertEquals("string", properties.get("DIAL_URL").get("type").asText());
        JsonNode tags = properties.get("AWS_SESSION_TAGS");
        assertEquals("object", tags.get("type").asText());
        assertEquals("string", tags.get("additionalProperties").get("type").asText());
        JsonNode labels = properties.get("GCP_LABELS");
        assertEquals("object", labels.get("type").asText());
        assertEquals("string", labels.get("additionalProperties").get("type").asText());
    }

    @Test
    void modelProviderSettingsHaveTheirTypes() throws Exception {
        var settings =
                """
                {"adapter": "bedrock", "HTTP_MAX_CONNECTIONS": 10, "HTTP_POOL_TIMEOUT": 10, "no_proxy": "a,b",
                 "SSE_HEARTBEAT_INTERVAL": 0, "AWS_SESSION_TAGS": {"team": "UserInfo.team"},
                 "GCP_LABELS": {"team": "UserInfo.team"},
                 "http_proxy": "http://proxy"}
                """;
        assertEquals(List.of(), errors(modelProvider, settings));
        assertEquals(
                List.of("/HTTP_MAX_CONNECTIONS: string found, integer expected"),
                errors(modelProvider, "{\"adapter\": \"openai\", \"HTTP_MAX_CONNECTIONS\": \"10\"}"));
        assertEquals(
                List.of("/HTTP_MAX_CONNECTIONS: number found, integer expected"),
                errors(modelProvider, "{\"adapter\": \"openai\", \"HTTP_MAX_CONNECTIONS\": 1.5}"));
        assertEquals(
                List.of("/DIAL_URL: integer found, string expected"),
                errors(modelProvider, "{\"adapter\": \"openai\", \"DIAL_URL\": 1}"));
        assertEquals(
                List.of("/AWS_SESSION_TAGS/team: integer found, string expected"),
                errors(modelProvider, "{\"adapter\": \"bedrock\", \"AWS_SESSION_TAGS\": {\"team\": 1}}"));
        assertEquals(
                List.of("/AWS_SESSION_TAGS: string found, object expected"),
                errors(modelProvider, "{\"adapter\": \"bedrock\", \"AWS_SESSION_TAGS\": \"{}\"}"));
        assertEquals(
                List.of("/GCP_LABELS/team: integer found, string expected"),
                errors(modelProvider, "{\"adapter\": \"vertexai\", \"GCP_LABELS\": {\"team\": 1}}"));
        assertEquals(
                List.of("/GCP_LABELS: string found, object expected"),
                errors(modelProvider, "{\"adapter\": \"vertexai\", \"GCP_LABELS\": \"{}\"}"));
        assertEquals(
                List.of(
                        ": property 'SOMETHING_NEW' is not defined in the schema and the schema does not allow additional properties"),
                errors(modelProvider, "{\"adapter\": \"openai\", \"SOMETHING_NEW\": \"x\"}"));
    }

    @Test
    void translatorEntryNamesItsDirectionAndTheSettingsOfIt() throws Exception {
        assertEquals(List.of(), errors(translator, "{\"direction\": \"anthropicMessagesToOpenaiResponses\"}"));
        assertEquals(
                List.of(),
                errors(
                        translator,
                        "{\"direction\": \"openaiResponsesToAnthropicMessages\", \"MAX_OUTPUT_TOKENS\": 4096}"));
        assertEquals(
                List.of(
                        ": required property 'direction' not found",
                        ": required property 'MAX_OUTPUT_TOKENS' not found",
                        ": required property 'direction' not found"),
                errors(translator, "{}"));
        assertEquals(
                List.of(
                        "/direction: must be the constant value 'anthropicMessagesToOpenaiResponses'",
                        ": required property 'MAX_OUTPUT_TOKENS' not found"),
                errors(translator, "{\"direction\": \"openaiResponsesToAnthropicMessages\"}"));
        assertEquals(
                List.of(
                        ": property 'MAX_OUTPUT_TOKENS' is not defined in the schema and the schema does not allow additional properties",
                        "/direction: must be the constant value 'openaiResponsesToAnthropicMessages'"),
                errors(
                        translator,
                        "{\"direction\": \"anthropicMessagesToOpenaiResponses\", \"MAX_OUTPUT_TOKENS\": 4096}"));
        assertEquals(
                List.of(
                        "/direction: must be the constant value 'anthropicMessagesToOpenaiResponses'",
                        ": property 'MAX_OUTPUT_TOKENS' is not defined in the schema and the schema does not allow additional properties",
                        "/MAX_OUTPUT_TOKENS: string found, integer expected"),
                errors(
                        translator,
                        "{\"direction\": \"openaiResponsesToAnthropicMessages\", \"MAX_OUTPUT_TOKENS\": \"x\"}"));
        assertEquals(
                List.of(
                        "/direction: must be the constant value 'anthropicMessagesToOpenaiResponses'",
                        "/direction: must be the constant value 'openaiResponsesToAnthropicMessages'",
                        ": required property 'MAX_OUTPUT_TOKENS' not found"),
                errors(translator, "{\"direction\": \"nothing\"}"));
    }
}
