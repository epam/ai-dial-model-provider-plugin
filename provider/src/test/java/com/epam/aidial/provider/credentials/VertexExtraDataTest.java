package com.epam.aidial.provider.credentials;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import com.epam.aidial.provider.upstream.VertexAi;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VertexExtraDataTest {

    private static AdapterRequest request(String extraData) {
        var headers = MultiMap.caseInsensitiveMultiMap();
        if (extraData != null) {
            headers.set("x-upstream-extra-data", extraData);
        }
        return Requests.of(
                HttpMethod.POST,
                "/anthropic/v1/messages",
                null,
                headers,
                Buffer.buffer(),
                Promise.<Void>promise().future());
    }

    @Test
    void absentOrEmptyHeaderHasNoMembers() {
        for (String header : new String[] {null, ""}) {
            var vertex = VertexExtraData.of(request(header));
            assertEquals(new VertexAi.Location("d", "p"), vertex.location("d", "p"));
        }
    }

    @Test
    void takesTheStringsAndLeavesTheEmptyAndNullToTheDefaults() {
        var vertex = VertexExtraData.of(
                request("""
                        {"region":"europe-west1","project":"é","n":1}"""));
        assertEquals(new VertexAi.Location("europe-west1", "é"), vertex.location("d", "p"));
        for (String empty : List.of("{}", "{\"region\":null,\"project\":\"\"}")) {
            var v = VertexExtraData.of(request(empty));
            assertEquals(new VertexAi.Location("d", "p"), v.location("d", "p"), empty);
        }
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"[]", "\"s\"", "1", "null", "nul", "{", "{} x"})
    void headerThatIsNotAnObjectIsRefused(String bad) {
        assertThrows(UpstreamRefusedException.class, () -> VertexExtraData.of(request(bad)));
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
            strings = {"{\"region\":1}", "{\"region\":true}", "{\"region\":[]}", "{\"project\":{}}", "{\"project\":0}"})
    void settingThatIsNotStringIsRefused(String bad) {
        assertThrows(UpstreamRefusedException.class, () -> VertexExtraData.of(request(bad)));
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"us.evil.com", "evil.com/x", "us@evil.com", "us central1", "US-CENTRAL1"})
    void regionThatIsNoRegionIsRefused(String region) {
        var extraData = "{\"region\":\"%s\"}".formatted(region);
        assertThrows(UpstreamRefusedException.class, () -> VertexExtraData.of(request(extraData)));
    }
}
