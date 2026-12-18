package com.epam.aidial.provider.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.testing.Requests;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UpstreamExtraDataTest {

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
    void absentOrEmptyHeaderHasNoMembers() throws Exception {
        for (String header : new String[] {null, ""}) {
            var bedrock = UpstreamExtraData.Bedrock.of(request(header));
            assertNull(bedrock.region());
            assertNull(bedrock.aws().accessKeyId());
        }
    }

    @Test
    void bedrockKeepsAbsentNullAndEmptyApart() throws Exception {
        var bedrock = UpstreamExtraData.Bedrock.of(
                request(
                        """
                        {"region":"","claude_client":"mantle","aws_access_key_id":null,"aws_secret_access_key":"s","aws_assume_role_arn":""}"""));
        assertEquals("", bedrock.region());
        assertEquals("mantle", bedrock.claudeClient());
        assertEquals("", bedrock.aws().accessKeyId(), "a null clears the setting");
        assertEquals("s", bedrock.aws().secretAccessKey());
        assertNull(bedrock.aws().sessionToken(), "absent keeps the setting");
        assertEquals("", bedrock.aws().assumeRoleArn());
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"[]", "\"s\"", "1", "null", "nul", "{", "{} x"})
    void headerThatIsNotAnObjectIsRefused(String bad) {
        assertThrows(UpstreamRefusedException.class, () -> UpstreamExtraData.Bedrock.of(request(bad)));
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
            strings = {
                "{\"region\":null}",
                "{\"claude_client\":null}",
                "{\"region\":1}",
                "{\"aws_access_key_id\":1}",
                "{\"aws_session_token\":false}"
            })
    void bedrockSettingThatIsNotAllowedIsRefused(String bad) {
        assertThrows(UpstreamRefusedException.class, () -> UpstreamExtraData.Bedrock.of(request(bad)));
    }
}
