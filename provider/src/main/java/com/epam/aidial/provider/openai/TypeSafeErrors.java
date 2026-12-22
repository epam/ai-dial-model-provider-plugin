package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.AdapterErrors;
import java.util.Map;

/** The failures of the TypeSafe System One routes, in the shape of TypeSafe's errors: {@code detail}. */
record TypeSafeErrors(int maxConnections) implements AdapterErrors {

    private static AdapterResponse detail(int status, String message) {
        return AdapterResponse.json(status, Json.encode(Map.of("detail", OpenAiErrors.truncateMiddle(message, 1024))));
    }

    @Override
    public AdapterResponse invalidRequest(String message) {
        return detail(400, message);
    }

    @Override
    public AdapterResponse tokenUnavailable() {
        return detail(401, AUTHENTICATION_FAILED);
    }

    @Override
    public AdapterResponse misconfigured(String message) {
        return detail(500, message);
    }

    @Override
    public AdapterResponse badGateway(String message) {
        return detail(502, message);
    }

    @Override
    public AdapterResponse awsRoleUnavailable() {
        return misconfigured(AWS_ROLE_UNAVAILABLE);
    }

    @Override
    public AdapterResponse awsCredentialsUnavailable() {
        return misconfigured(AWS_CREDENTIALS_UNAVAILABLE);
    }

    @Override
    public AdapterResponse poolExhausted() {
        return detail(503, POOL_EXHAUSTED + " (HTTP_MAX_CONNECTIONS=" + maxConnections + ")");
    }

    @Override
    public AdapterResponse timeout() {
        return detail(504, TIMEOUT);
    }

    @Override
    public AdapterResponse internalError() {
        return misconfigured(INTERNAL_ERROR);
    }

    @Override
    public AdapterResponse connectionFailed() {
        return detail(502, "Error communicating with TypeSafe");
    }
}
