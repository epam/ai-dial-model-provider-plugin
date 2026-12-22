package com.epam.aidial.provider.vertexai;

import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.json.Json;
import com.epam.aidial.provider.upstream.AdapterErrors;
import java.util.LinkedHashMap;
import java.util.Map;

/** The failures of the vertexai plugin's routes, in the shape of Google's errors: {@code error}. */
final class GoogleErrors implements AdapterErrors {

    private final int maxConnections;

    GoogleErrors(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    private static AdapterResponse error(int code, String status, String message) {
        var e = new LinkedHashMap<String, Object>();
        e.put("code", code);
        e.put("message", message);
        e.put("status", status);
        return AdapterResponse.json(code, Json.encode(Map.of("error", e)));
    }

    @Override
    public AdapterResponse invalidRequest(String message) {
        return error(400, "INVALID_ARGUMENT", message);
    }

    @Override
    public AdapterResponse tokenUnavailable() {
        return error(401, "UNAUTHENTICATED", AUTHENTICATION_FAILED);
    }

    /** No detail of the settings reaches the client. */
    @Override
    public AdapterResponse misconfigured(String message) {
        return internalError();
    }

    @Override
    public AdapterResponse badGateway(String message) {
        return error(502, "BAD_GATEWAY", message);
    }

    @Override
    public AdapterResponse awsRoleUnavailable() {
        return error(500, "INTERNAL", AWS_ROLE_UNAVAILABLE);
    }

    @Override
    public AdapterResponse awsCredentialsUnavailable() {
        return error(500, "INTERNAL", AWS_CREDENTIALS_UNAVAILABLE);
    }

    @Override
    public AdapterResponse poolExhausted() {
        return error(503, "UNAVAILABLE", POOL_EXHAUSTED + " (HTTP_MAX_CONNECTIONS=" + maxConnections + ")");
    }

    @Override
    public AdapterResponse timeout() {
        return error(504, "DEADLINE_EXCEEDED", TIMEOUT);
    }

    @Override
    public AdapterResponse internalError() {
        return error(500, "INTERNAL", INTERNAL_ERROR);
    }

    @Override
    public AdapterResponse connectionFailed() {
        return error(502, "BAD_GATEWAY", "Error communicating with Google");
    }
}
