package com.epam.aidial.provider.vertexai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.core.Config;
import com.epam.aidial.provider.defined.ApiDefinitions;
import com.epam.aidial.provider.defined.Vendors;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The upstream of a request, and so its vendor, is told by the plugin, the endpoint and the extra data, and by nothing
 * else.
 */
class VertexAiVendorsTest {

    private final Vendors<VertexAddress> vendors = VertexAiDefinedApis.geminiDecisionsVendors(
            Config.from(Map.of("GCP_PROJECT_ID", "p", "GCP_DEFAULT_REGION", "global")),
            aborted -> Future.succeededFuture("gtok"));

    private static AdapterRequest request(String endpoint, String key, String extraData) {
        var headers = MultiMap.caseInsensitiveMultiMap();
        if (endpoint != null) {
            headers.add("X-Upstream-Endpoint", endpoint);
        }
        if (key != null) {
            headers.add("X-Upstream-Key", key);
        }
        if (extraData != null) {
            headers.add("X-Upstream-Extra-Data", extraData);
        }
        return Requests.of(
                HttpMethod.POST,
                "/gemini/v1beta/decisions",
                null,
                headers,
                Buffer.buffer("{}"),
                Promise.<Void>promise().future());
    }

    private String vendorOf(String endpoint, String key, String extraData) {
        var address = VertexAddress.of(request(endpoint, key, extraData));
        return vendors.of(address, ApiDefinitions.GEMINI_DECISIONS).name();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            nullValues = "null",
            value = {
                "null|null|Vertex AI",
                "null|k|Vertex AI",
                "https://aiplatform.googleapis.com/v1/projects/p/locations/global/decisions|null|Vertex AI",
                "https://us-central1-aiplatform.googleapis.com/v1/projects/p/locations/us-central1/decisions|k|Vertex AI",
                "https://aiplatform.us.rep.googleapis.com/v1/projects/p/locations/us/decisions|null|Vertex AI",
                "https://generativelanguage.googleapis.com/v1beta/decisions|k|Gemini API platform",
                "https://generativelanguage.googleapis.com/v1beta/decisions|null|Gemini API platform",
                "http://localhost:8000/v1beta/decisions|k|Gemini API platform",
                "https://aiplatform.googleapis.com.evil.example/v1beta/decisions|k|Gemini API platform",
                "https://evil.example/aiplatform.googleapis.com/v1beta/decisions|k|Gemini API platform",
                "http://gemini_proxy:8000/v1beta/decisions|k|Gemini API platform",
            })
    void everyUpstreamHasOneVendor(String endpoint, String key, String vendor) {
        assertEquals(vendor, vendorOf(endpoint, key, null));
    }

    @Test
    void theExtraDataDoesNotChangeTheVendorOfAnEndpoint() {
        var extra = "{\"region\":\"global\",\"project\":\"p\"}";

        assertEquals(
                "Gemini API platform",
                vendorOf("https://generativelanguage.googleapis.com/v1beta/decisions", "k", extra));
        assertEquals("Vertex AI", vendorOf(null, null, extra));
    }

    @Test
    void vertexAiBuildsItsUrlFromTheExtraDataOrTheSettings() {
        var api = ApiDefinitions.GEMINI_DECISIONS;

        var fromExtra = vendors.resolve(request(null, null, "{\"region\":\"us\",\"project\":\"q\"}"), api);
        var fromSettings = vendors.resolve(request(null, null, null), api);

        assertEquals("https://aiplatform.us.rep.googleapis.com/v1/projects/q/locations/us/decisions", fromExtra.url());
        assertEquals("https://aiplatform.googleapis.com/v1/projects/p/locations/global/decisions", fromSettings.url());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/v1beta/decisions",
                "not a url",
                "http:///v1beta/decisions",
            })
    void endpointThatIsNoUrlWithHostIsRefused(String endpoint) {
        var e = assertThrows(UpstreamRefusedException.class, () -> VertexAddress.of(request(endpoint, null, null)));
        assertEquals("Invalid upstream endpoint format", e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "[]",
                "not json",
                "{\"region\":1}",
                "{\"region\":\"a/b\"}",
            })
    void extraDataThatIsNotWhatThisUpstreamReadsIsRefused(String extraData) {
        assertThrows(UpstreamRefusedException.class, () -> VertexAddress.of(request(null, null, extraData)));
    }
}
