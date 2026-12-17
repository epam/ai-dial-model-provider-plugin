package com.epam.aidial.provider.openai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.credentials.AzureAd;
import com.epam.aidial.provider.defined.ApiDefinitions;
import com.epam.aidial.provider.defined.Vendors;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The upstream of a request, and so its vendor, is told by the plugin, the endpoint and the extra data, and by nothing
 * else.
 */
class OpenAiVendorsTest {

    private static final String PLATFORM = "OpenAI platform";

    private final Vendors<UpstreamAddress> vendors =
            OpenAiDefinedApis.decisionsVendors(new AzureAd((scope, aborted) -> Future.succeededFuture("aad"), "scope"));

    private final Vendors<UpstreamAddress> systemOneVendors =
            OpenAiDefinedApis.systemOneVendors(new AzureAd((scope, aborted) -> Future.succeededFuture("aad"), "scope"));

    private static AdapterRequest request(String endpoint, String extraData) {
        var headers = MultiMap.caseInsensitiveMultiMap();
        if (endpoint != null) {
            headers.add("X-Upstream-Endpoint", endpoint);
        }
        if (extraData != null) {
            headers.add("X-Upstream-Extra-Data", extraData);
        }
        return Requests.of(
                HttpMethod.POST,
                "/openai/v1/decisions",
                null,
                headers,
                Buffer.buffer("{}"),
                Promise.<Void>promise().future());
    }

    private String vendorOf(String endpoint, String extraData) {
        var address = UpstreamAddress.of(request(endpoint, extraData));
        return vendors.of(address, ApiDefinitions.OPENAI_DECISIONS).name();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "https://api.openai.com/v1/decisions|OpenAI platform",
                "https://my-resource.openai.azure.com/openai/v1/decisions|Azure OpenAI",
                "https://MY-RESOURCE.OpenAI.Azure.com/openai/v1/decisions|Azure OpenAI",
                "https://my-resource.cognitiveservices.azure.com/openai/v1/decisions|Azure OpenAI",
                "https://my-resource.services.ai.azure.com/openai/v1/decisions|Azure OpenAI",
                "https://my-resource.openai.azure.com/openai/decisions|Azure OpenAI",
                "https://gateway.internal:8443/openai/v1/decisions|OpenAI platform",
                "http://localhost:8000/v1/decisions|OpenAI platform",
                "https://bedrock-mantle.us-east-1.api.aws/openai/v1/decisions|OpenAI platform",
                "https://openai.azure.com.evil.example/openai/v1/decisions|OpenAI platform",
                "http://vllm_server:8000/v1/decisions|OpenAI platform",
                "http://user:secret@my_resource.openai.azure.com:443/openai/v1/decisions|Azure OpenAI",
                "https://evil.example/x.openai.azure.com/openai/v1/decisions|OpenAI platform",
            })
    void everyEndpointHasOneVendor(String endpoint, String vendor) {
        assertEquals(vendor, vendorOf(endpoint, null));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "https://api.openai.com/v1/decisions|{\"vendor\":\"gcp\"}",
                "https://my-resource.openai.azure.com/openai/v1/decisions|{\"vendor\":\"gcp\"}",
                "https://api.openai.com/v1/decisions|{\"vendor\":\"alibaba-cloud\"}",
            })
    void vendorOfAnotherApiNamedByTheExtraDataIsRefused(String endpoint, String extraData) {
        var address = UpstreamAddress.of(request(endpoint, extraData));

        assertThrows(UpstreamRefusedException.class, () -> vendors.of(address, ApiDefinitions.OPENAI_DECISIONS)
                .name());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "https://api.typesafe.ai/v1/systemone|TypeSafe platform",
                "https://my-workspace.cloud.databricks.com/ai-gateway/typesafe/v1/systemone|TypeSafe platform",
                "http://typesafe_server:8000/v1/systemone|TypeSafe platform",
                "https://my-resource.services.ai.azure.com/providers/microsoft/v1/systemone|Microsoft Foundry",
                "https://my-resource.cognitiveservices.azure.com/providers/microsoft/v1/systemone|Microsoft Foundry",
                "https://my-resource.openai.azure.com/providers/microsoft/v1/systemone|Microsoft Foundry",
                "https://evil.example/x.services.ai.azure.com/providers/microsoft/v1/systemone|TypeSafe platform",
            })
    void everySystemOneEndpointHasOneVendor(String endpoint, String vendor) {
        var address = UpstreamAddress.of(request(endpoint, null));

        assertEquals(
                vendor,
                systemOneVendors.of(address, ApiDefinitions.TYPESAFE_SYSTEM_ONE).name());
    }

    @Test
    void theExtraDataThatMakesNoVendorLeavesTheEndpointToTell() {
        assertEquals(PLATFORM, vendorOf("https://api.openai.com/v1/decisions", "{\"headers_to_proxy\":[\"X-A\"]}"));
    }

    @Test
    void noEndpointIsRefused() {
        var e = assertThrows(UpstreamRefusedException.class, () -> UpstreamAddress.of(request(null, null)));
        assertEquals("X-UPSTREAM-ENDPOINT header is missing in the request.", e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/v1/decisions",
                "not a url",
                "http:///v1/decisions",
            })
    void endpointThatIsNoUrlWithHostIsRefused(String endpoint) {
        var e = assertThrows(UpstreamRefusedException.class, () -> UpstreamAddress.of(request(endpoint, null)));
        assertEquals("Invalid upstream endpoint format", e.getMessage());
    }
}
