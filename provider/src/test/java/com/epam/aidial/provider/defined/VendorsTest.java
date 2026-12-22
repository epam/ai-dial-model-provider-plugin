package com.epam.aidial.provider.defined;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.List;
import org.junit.jupiter.api.Test;

class VendorsTest {

    private record Named(String name, boolean claims) implements Vendor<String> {

        @Override
        public boolean claims(String address) {
            return claims;
        }

        @Override
        public Upstream upstream(String address, ApiDefinition api) {
            return new Upstream(name + address, MultiMap.caseInsensitiveMultiMap(), context -> null);
        }
    }

    private static final ApiDefinition API = ApiDefinitions.OPENAI_DECISIONS;

    private static AdapterRequest request(String endpoint) {
        return Requests.of(
                HttpMethod.POST,
                "/openai/v1/decisions",
                null,
                MultiMap.caseInsensitiveMultiMap().add("X-Upstream-Endpoint", endpoint),
                Buffer.buffer("{}"),
                Promise.<Void>promise().future());
    }

    @Test
    void theVendorThatClaimsTheAddressServesIt() {
        var azure = new Named("azure:", false);
        var platform = new Named("platform:", true);
        var vendors = new Vendors<>("p", AdapterRequest::endpoint, List.of(azure, platform));

        assertSame(platform, vendors.of("x", API));
        assertEquals("platform:e", vendors.resolve(request("e"), API).url());
    }

    @Test
    void anAddressNoVendorClaimsIsRefused() {
        var vendors = new Vendors<>("p", AdapterRequest::endpoint, List.of(new Named("a", false)));

        var e = assertThrows(UpstreamRefusedException.class, () -> vendors.resolve(request("e"), API));
        assertEquals("The p plugin does not serve the OpenAI Decisions API from this upstream", e.getMessage());
        assertEquals(UpstreamRefusedException.Kind.BAD_GATEWAY, e.kind());
    }

    @Test
    void overlappingVendorsFail() {
        var vendors = new Vendors<>("p", AdapterRequest::endpoint, List.of(new Named("a", true), new Named("b", true)));

        var e = assertThrows(IllegalStateException.class, () -> vendors.resolve(request("e"), API));
        assertEquals("The vendors of the p plugin overlap: [a, b]", e.getMessage());
    }

    @Test
    void theAddressIsReadOnceAndItsRefusalIsTheRequests() {
        var vendors = new Vendors<String>(
                "p",
                r -> {
                    throw UpstreamRefusedException.missingEndpoint();
                },
                List.of());

        assertThrows(UpstreamRefusedException.class, () -> vendors.resolve(request("e"), API));
    }

    @Test
    void theClientAndUpstreamPathsOfAnApiAreOneAndTheSamePathBelowDifferentBases() {
        assertEquals("/openai/v1/decisions", API.clientPath());
        assertEquals("/v1/decisions", API.upstreamPath());
    }
}
