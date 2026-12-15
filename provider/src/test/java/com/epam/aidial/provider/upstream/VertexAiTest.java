package com.epam.aidial.provider.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class VertexAiTest {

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
    void messagesEndpointIsTheAnthropicPublisherOfTheGivenBase() {
        assertEquals(
                "http://mock/v1/projects/p1/locations/us/publishers/anthropic/models",
                VertexAi.messagesEndpoint("http://mock/v1", "p1", "us"));
    }

    @Test
    void messagesEndpointTakesTheBaseUrlOfTheRegionWithoutOne() {
        var expected =
                "https://aiplatform.eu.rep.googleapis.com/v1/projects/p1/locations/eu/publishers/anthropic/models";
        assertEquals(expected, VertexAi.messagesEndpoint(null, "p1", "eu"));
        assertEquals(expected, VertexAi.messagesEndpoint("", "p1", "eu"));
    }

    @Test
    void responsesEndpointIsTheOpenAiPublisherOfTheGivenBase() {
        assertEquals(
                "http://mock/v1/projects/p1/locations/us/publishers/openai/v1/responses",
                VertexAi.responsesEndpoint("http://mock/v1", "p1", "us"));
    }

    @Test
    void responsesEndpointTakesTheBaseUrlOfTheRegionWithoutOne() {
        var expected = "https://europe-west4-aiplatform.googleapis.com/v1/projects/p1/locations/europe-west4"
                + "/publishers/openai/v1/responses";
        assertEquals(expected, VertexAi.responsesEndpoint(null, "p1", "europe-west4"));
        assertEquals(expected, VertexAi.responsesEndpoint("", "p1", "europe-west4"));
    }
}
