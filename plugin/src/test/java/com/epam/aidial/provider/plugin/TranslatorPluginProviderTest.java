package com.epam.aidial.provider.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.core.plugin.PluginProvider.Problem;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class TranslatorPluginProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final TranslatorPluginProvider provider = new TranslatorPluginProvider();

    private static ObjectNode node(String json) throws Exception {
        return (ObjectNode) MAPPER.readTree(json);
    }

    @Test
    void theMessagesToResponsesTranslatorHasNoSettingsBesidesItsDirection() throws Exception {
        assertEquals(List.of(), provider.validate(node("{\"direction\":\"anthropicMessagesToOpenaiResponses\"}")));
    }

    @Test
    void responsesToMessagesTranslatorNeedsPositiveMaxOutputTokens() throws Exception {
        assertEquals(
                List.of(),
                provider.validate(
                        node("{\"direction\":\"openaiResponsesToAnthropicMessages\",\"MAX_OUTPUT_TOKENS\":4096}")));
        assertEquals(
                List.of(new Problem("MAX_OUTPUT_TOKENS", "MAX_OUTPUT_TOKENS must be positive (plugin settings)")),
                provider.validate(
                        node("{\"direction\":\"openaiResponsesToAnthropicMessages\",\"MAX_OUTPUT_TOKENS\":0}")));
        assertEquals(
                1,
                provider.validate(node("{\"direction\":\"openaiResponsesToAnthropicMessages\"}"))
                        .size());
    }

    @Test
    void unknownDirectionIsProblemAndCannotBeCreated() throws Exception {
        assertEquals(
                List.of(new Problem("direction", "the translator's settings are invalid")),
                provider.validate(node("{\"direction\":\"nothing\"}")));
        assertThrows(IllegalArgumentException.class, () -> provider.create(node("{\"direction\":\"nothing\"}"), null));
    }
}
