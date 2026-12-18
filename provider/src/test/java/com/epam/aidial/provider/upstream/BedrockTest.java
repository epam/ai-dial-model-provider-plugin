package com.epam.aidial.provider.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    @ValueSource(strings = {"us.evil.com", "evil.com/", "us@evil.com", "us:443", "US-EAST-1", "us-east-1\n"})
    void regionThatCouldRedirectTheRequestIsRefused(String region) {
        assertFalse(Bedrock.isRegion(region));
    }

    @Test
    void noRegionIsLeftToTheSettings() {
        assertTrue(Bedrock.isRegion(null));
        assertTrue(Bedrock.isRegion(""));
    }

    @Test
    void baseUrlsAreOfTheRegion() {
        assertEquals(
                "https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1",
                Bedrock.runtimeUrl("us-east-1") + "/openai/v1");
        assertEquals(
                "https://bedrock-mantle.us-east-1.api.aws/openai/v1", Bedrock.mantleUrl("us-east-1") + "/openai/v1");
        assertEquals(
                "https://bedrock-runtime.us-east-1.amazonaws.com/openai/v1",
                Bedrock.openaiBaseUrl(BedrockEndpoint.BEDROCK_RUNTIME, "us-east-1"));
        assertEquals(
                "https://bedrock-mantle.us-east-1.api.aws/openai/v1",
                Bedrock.openaiBaseUrl(BedrockEndpoint.BEDROCK_MANTLE, "us-east-1"));
    }

    @Test
    void locateTakesTheEndpointAndTheRegionOfTheUrl() {
        assertEquals(
                new Bedrock.Location(BedrockEndpoint.BEDROCK_MANTLE, "us-east-1"),
                Bedrock.locate("https://bedrock-mantle.us-east-1.api.aws/v1/responses"));
        assertEquals(
                new Bedrock.Location(BedrockEndpoint.BEDROCK_RUNTIME, "eu-west-1"),
                Bedrock.locate("http://bedrock-runtime.eu-west-1.amazonaws.com"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://api.openai.com/v1",
                "https://bedrock-mantle.us-east-1.api.aws.evil.com/v1",
                "https://evil.com/bedrock-runtime.us-east-1.amazonaws.com",
                "https://bedrock-runtime.us.evil.com.amazonaws.com/v1",
                ""
            })
    void locateIgnoresAnyOtherUrl(String url) {
        assertNull(Bedrock.locate(url));
    }
}
