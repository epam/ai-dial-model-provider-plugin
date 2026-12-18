package com.epam.aidial.provider.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VertexAiTest {

    @ParameterizedTest
    @ValueSource(strings = {"global", "us", "eu", "us-central1", "europe-west4", "northamerica-northeast1"})
    void regionsOfVertexAiAreAccepted(String region) {
        assertTrue(VertexAi.isRegion(region));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "us.evil.com",
                "evil.com/",
                "us@evil.com",
                "us:443",
                "us/../x",
                "us?x=1",
                "us#",
                "us central1",
                "us-central1\n",
                "US-CENTRAL1",
                "us_central1",
                "é"
            })
    void regionThatCouldRedirectTheRequestIsRefused(String region) {
        assertFalse(VertexAi.isRegion(region));
    }

    @Test
    void noRegionIsLeftToTheSettings() {
        assertTrue(VertexAi.isRegion(null));
        assertTrue(VertexAi.isRegion(""));
    }

    @Test
    void locationTakesTheExtraDataElseTheSettings() {
        assertEquals(new VertexAi.Location("us", "p1"), VertexAi.Location.of("us", "p1", "d", "dp"));
        assertEquals(new VertexAi.Location("d", "dp"), VertexAi.Location.of(null, "", "d", "dp"));
    }

    @Test
    void locationWithNoRegionOrNoProjectAnywhereIsRefused() {
        assertThrows(UpstreamRefusedException.class, () -> VertexAi.Location.of(null, "p1", "", "dp"));
        assertThrows(UpstreamRefusedException.class, () -> VertexAi.Location.of("us", "", "d", ""));
    }

    @Test
    void locationBaseUrlIsBelowTheLocationNotThePublishers() {
        assertEquals(
                "https://aiplatform.googleapis.com/v1/projects/p1/locations/global",
                VertexAi.baseUrl(null, new VertexAi.Location("global", "p1")));
        assertEquals(
                "http://mock/projects/p1/locations/us",
                VertexAi.baseUrl("http://mock", new VertexAi.Location("us", "p1")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "aiplatform.googleapis.com",
                "us-central1-aiplatform.googleapis.com",
                "europe-west4-aiplatform.googleapis.com",
                "aiplatform.us.rep.googleapis.com",
                "aiplatform.eu.rep.googleapis.com"
            })
    void hostsOfVertexAiAreRecognized(String host) {
        assertTrue(VertexAi.isHost(host));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "generativelanguage.googleapis.com",
                "aiplatform.googleapis.com.evil.example",
                "evil.example",
                "xaiplatform.googleapis.com",
                "aiplatform.googleapis.com.",
                "localhost",
                ""
            })
    void otherHostsAreNot(String host) {
        assertFalse(VertexAi.isHost(host));
    }

    @Test
    void baseUrlIsTheGlobalHostForGlobal() {
        assertEquals("https://aiplatform.googleapis.com/v1", VertexAi.baseUrl("global"));
    }

    @Test
    void baseUrlIsTheRepHostForTheMultiRegions() {
        assertEquals("https://aiplatform.us.rep.googleapis.com/v1", VertexAi.baseUrl("us"));
        assertEquals("https://aiplatform.eu.rep.googleapis.com/v1", VertexAi.baseUrl("eu"));
    }

    @Test
    void baseUrlIsTheRegionalHostForOneRegion() {
        assertEquals("https://europe-west4-aiplatform.googleapis.com/v1", VertexAi.baseUrl("europe-west4"));
    }

    @Test
    void messagesBaseUrlIsTheAnthropicPublisherOfTheGivenBase() {
        assertEquals(
                "http://mock/v1/projects/p1/locations/us/publishers/anthropic/models",
                VertexAi.anthropicBaseUrl("http://mock/v1", new VertexAi.Location("us", "p1")));
    }

    @Test
    void messagesBaseUrlTakesTheBaseUrlOfTheRegionWithoutOne() {
        var expected =
                "https://aiplatform.eu.rep.googleapis.com/v1/projects/p1/locations/eu/publishers/anthropic/models";
        assertEquals(expected, VertexAi.anthropicBaseUrl(null, new VertexAi.Location("eu", "p1")));
        assertEquals(expected, VertexAi.anthropicBaseUrl("", new VertexAi.Location("eu", "p1")));
    }

    @Test
    void responsesBaseUrlIsTheOpenAiPublisherOfTheGivenBase() {
        assertEquals(
                "http://mock/v1/projects/p1/locations/us/publishers/openai/v1",
                VertexAi.openaiBaseUrl("http://mock/v1", new VertexAi.Location("us", "p1")));
    }

    @Test
    void responsesBaseUrlTakesTheBaseUrlOfTheRegionWithoutOne() {
        var expected = "https://europe-west4-aiplatform.googleapis.com/v1/projects/p1/locations/europe-west4"
                + "/publishers/openai/v1";
        assertEquals(expected, VertexAi.openaiBaseUrl(null, new VertexAi.Location("europe-west4", "p1")));
        assertEquals(expected, VertexAi.openaiBaseUrl("", new VertexAi.Location("europe-west4", "p1")));
    }
}
