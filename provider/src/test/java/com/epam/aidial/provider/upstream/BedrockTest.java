package com.epam.aidial.provider.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BedrockTest {

    @ParameterizedTest
    @ValueSource(strings = {"us-east-1", "eu-west-1", "us-gov-west-1", "ap-southeast-2"})
    void awsRegionsAreAccepted(String region) {
        assertTrue(Bedrock.isRegion(region));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "us.evil.com", "evil.com/", "us@evil.com", "us:443", "US-EAST-1", "us-east-1\n"})
    void regionThatCouldRedirectTheRequestIsRefused(String region) {
        assertFalse(Bedrock.isRegion(region));
    }

    @Test
    void baseUrlsAreOfTheRegion() {
        assertEquals("https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1", Bedrock.runtimeBaseUrl("us-east-1"));
        assertEquals("https://bedrock-mantle.us-east-1.api.aws/openai/v1", Bedrock.mantleBaseUrl("us-east-1"));
        assertEquals(
                "https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1",
                Bedrock.baseUrl(BedrockEndpoint.BEDROCK_RUNTIME, "us-east-1"));
        assertEquals(
                "https://bedrock-mantle.us-east-1.api.aws/openai/v1",
                Bedrock.baseUrl(BedrockEndpoint.BEDROCK_MANTLE, "us-east-1"));
    }
}
