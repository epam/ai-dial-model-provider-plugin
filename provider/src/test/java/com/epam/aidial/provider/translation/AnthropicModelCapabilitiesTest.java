package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.provider.translation.AnthropicModelCapabilities.SystemMessages;
import com.epam.aidial.provider.translation.AnthropicModelCapabilities.Thinking;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class AnthropicModelCapabilitiesTest {

    @Test
    void theNewestModelsOnlyThinkAdaptivelyAndTakeNoSampling() {
        for (String model : new String[] {
            "claude-sonnet-5-5",
            "claude-opus-5-5",
            "claude-haiku-5-5",
            "claude-fable-5-2",
            "global.anthropic.claude-sonnet-5-5"
        }) {
            var capabilities = AnthropicModelCapabilities.of(model);
            assertEquals(Thinking.ADAPTIVE_ONLY, capabilities.thinking(), model);
            assertFalse(capabilities.takesSampling(), model);
            assertFalse(capabilities.canDisableThinking(), model);
            assertEquals(OptionalInt.of(128_000), capabilities.maxOutputTokens(), model);
        }
    }

    @Test
    void theMiddleGenerationThinksAdaptivelyAndMayBeTold() {
        var capabilities = AnthropicModelCapabilities.of("claude-opus-4-7");
        assertEquals(Thinking.ADAPTIVE, capabilities.thinking());
        assertTrue(capabilities.takesSampling());
        assertTrue(capabilities.canDisableThinking());
        assertEquals(
                OptionalInt.of(64_000),
                AnthropicModelCapabilities.of("claude-sonnet-4-6").maxOutputTokens());
    }

    @Test
    void olderModelsThinkWithBudget() {
        assertEquals(
                Thinking.BUDGET,
                AnthropicModelCapabilities.of("claude-sonnet-4-5-20250929").thinking());
        assertEquals(
                OptionalInt.of(64_000),
                AnthropicModelCapabilities.of("claude-haiku-4-5").maxOutputTokens());
        assertEquals(
                OptionalInt.of(32_000),
                AnthropicModelCapabilities.of("claude-opus-4-1").maxOutputTokens());
        assertEquals(
                OptionalInt.of(64_000),
                AnthropicModelCapabilities.of("claude-3-7-sonnet-latest").maxOutputTokens());
    }

    @Test
    void nameItDoesNotKnowIsConservativeCase() {
        var capabilities = AnthropicModelCapabilities.of("my-deployment");
        assertEquals(Thinking.ADAPTIVE, capabilities.thinking());
        assertTrue(capabilities.takesSampling());
        assertEquals(OptionalInt.empty(), capabilities.maxOutputTokens());
    }

    @Test
    void systemMessagesStandWhereTheDocumentationAllowsThem() {
        for (String model : new String[] {
            "claude-fable-5-2", "claude-mythos-5-1", "claude-opus-5", "claude-opus-5-5", "claude-opus-4-8"
        }) {
            assertEquals(
                    SystemMessages.AFTER_USER,
                    AnthropicModelCapabilities.of(model).systemMessages(),
                    model);
        }
        for (String model :
                new String[] {"claude-sonnet-5-5", "claude-haiku-5-5", "global.anthropic.claude-haiku-5-5"}) {
            assertEquals(
                    SystemMessages.AFTER_USER_TEXT,
                    AnthropicModelCapabilities.of(model).systemMessages(),
                    model);
        }
    }

    @Test
    void otherModelsTakeNoSystemMessage() {
        for (String model : new String[] {
            "claude-sonnet-5",
            "claude-sonnet-4-6",
            "claude-opus-4-7",
            "claude-haiku-4-5-20251001",
            "claude-3-7-sonnet-latest",
            "claude-mythos-preview",
            "my-deployment"
        }) {
            assertEquals(
                    SystemMessages.NONE, AnthropicModelCapabilities.of(model).systemMessages(), model);
        }
    }
}
