package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The format is the contract with the next turn: pinned to the character. */
class MessagesReasoningWrapperTest {

    @Test
    void signedThinkingIsCompactJsonInTheDeclaredOrder() {
        assertEquals(
                "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                        + "\"model\":\"claude-x\",\"thinking\":\"hm\",\"signature\":\"SIG\"}}",
                MessagesReasoningWrapper.signed("claude-x", "hm", "SIG").encode());
    }

    @Test
    void redactedThinkingHasNoTextAndNoSignature() {
        assertEquals(
                "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                        + "\"model\":\"claude-x\",\"redacted\":\"DATA\"}}",
                MessagesReasoningWrapper.redacted("claude-x", "DATA").encode());
    }

    @Test
    void decodedBackWhatItEncodes() {
        var wrapper = MessagesReasoningWrapper.signed("claude-x", "a\n\"b\"", "S/=");
        assertEquals(Optional.of(wrapper), MessagesReasoningWrapper.decode(wrapper.encode(), "claude-x"));
        var redacted = MessagesReasoningWrapper.redacted("claude-x", "R");
        assertEquals(Optional.of(redacted), MessagesReasoningWrapper.decode(redacted.encode(), "claude-x"));
    }

    @Test
    void wrapperOfAnotherModelIsNotOurs() {
        assertTrue(MessagesReasoningWrapper.decode(
                        MessagesReasoningWrapper.signed("claude-x", "t", "s").encode(), "claude-y")
                .isEmpty());
    }

    @Test
    void nothingElseIsWrapper() {
        for (String content : new String[] {
            "",
            "gAAAAABn_openai_encrypted",
            "{}",
            "[]",
            "null",
            "{\"dial_translator_reasoning_wrapper\":null}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":2,\"interface\":\"anthropicMessages\","
                    + "\"model\":\"m\",\"thinking\":\"t\",\"signature\":\"s\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                    + "\"model\":\"m\",\"thinking\":\"t\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                    + "\"model\":\"m\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                    + "\"model\":\"m\",\"redacted\":1}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"anthropicMessages\","
                    + "\"model\":\"m\",\"redacted\":\"R\"}}x",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"model\":\"m\",\"redacted\":\"R\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"openaiResponses\","
                    + "\"model\":\"m\",\"redacted\":\"R\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":1,\"interface\":\"other\","
                    + "\"model\":\"m\",\"redacted\":\"R\"}}",
            "{\"dial_translator_reasoning_wrapper\":{\"version\":2,\"interface\":\"openaiResponses\","
                    + "\"id\":\"i\",\"encrypted_content\":\"E\"}}"
        }) {
            assertTrue(MessagesReasoningWrapper.decode(content, "m").isEmpty(), content);
        }
    }
}
