package com.epam.aidial.provider.translation;

import com.epam.aidial.provider.anthropic.AnthropicErrors;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.json.Json;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

final class ErrorCodes {

    /** The error codes of the Responses API, and the error types DIAL writes into a stream, that blame the request. */
    private static final Set<String> REQUEST_FAULTS = Set.of(
            "invalid_request_error",
            "context_length_exceeded",
            "invalid_prompt",
            "bio_policy",
            "invalid_image",
            "invalid_image_format",
            "invalid_base64_image",
            "invalid_image_url",
            "invalid_image_mode",
            "image_too_large",
            "image_too_small",
            "image_parse_error",
            "image_content_policy_violation",
            "image_file_too_large",
            "image_file_not_found",
            "unsupported_image_media_type",
            "empty_image_file",
            "failed_to_download_image");

    private ErrorCodes() {}

    record ClientError(int status, String message) {}

    static ClientError clientError(int status, String code, String message) {
        // A Claude Code-specific error modification:
        // when the request is too big (in any of the multiple possible ways),
        // return status code 400 with a message starting with the specific prefix -
        // this triggers auto-compaction in Claude Code.
        //
        // When the error is returned as-is, Claude Code stops,
        // so that a manual intervention from the user is required.
        var prefix = "prompt is too long";
        var lower = message.toLowerCase(Locale.ROOT);
        var sizeLimit = status == 413
                || (status >= 400 && status < 500 && lower.contains("maximum number of images"))
                || code.equals("context_length_exceeded");
        if (!sizeLimit) {
            return new ClientError(status, message);
        }
        return new ClientError(400, lower.startsWith(prefix) ? message : prefix + ": " + message);
    }

    /** The HTTP status of a failed response's error code: 429, 504, 400 for a fault of the request, else 500. */
    static int statusOfResponsesCode(String code) {
        if (code.equals("rate_limit_exceeded")) {
            return 429;
        }
        if (code.equals("vector_store_timeout")) {
            return 504;
        }
        return REQUEST_FAULTS.contains(code) ? 400 : 500;
    }

    /**
     * The {@code error.type} of an HTTP status. The other 4xx statuses are an invalid request, as Anthropic answers
     * them; any other status is an API error.
     */
    static String anthropicType(int status) {
        return switch (status) {
            case 400 -> "invalid_request_error";
            case 401 -> "authentication_error";
            case 402 -> "billing_error";
            case 403 -> "permission_error";
            case 404 -> "not_found_error";
            case 409 -> "conflict_error";
            case 413 -> "request_too_large";
            case 429 -> "rate_limit_error";
            case 504 -> "timeout_error";
            case 503, 529 -> "overloaded_error";
            default -> status >= 400 && status < 500 ? "invalid_request_error" : "api_error";
        };
    }

    /** The {@code error.type} of an HTTP status in the Responses API's (OpenAI's) error body. */
    static String openAiType(int status) {
        return switch (status) {
            case 401 -> "authentication_error";
            case 403 -> "permission_error";
            case 404 -> "not_found_error";
            case 429 -> "rate_limit_error";
            default -> status >= 400 && status < 500 ? "invalid_request_error" : "server_error";
        };
    }

    /**
     * The {@code error.code} of a failure: the codes clients act on ({@code context_length_exceeded} makes them compact
     * their history), else none.
     */
    static @Nullable String openAiCode(int status, String message) {
        if (status == 429) {
            return "rate_limit_exceeded";
        }
        if (status == 401) {
            return "invalid_api_key";
        }
        return status == 400 && message.contains("prompt is too long") ? "context_length_exceeded" : null;
    }

    /** The error code of a failed response (or stream) for an Anthropic {@code error.type}. */
    static String responsesCodeOfAnthropicType(String anthropicType) {
        return switch (anthropicType) {
            case "rate_limit_error" -> "rate_limit_exceeded";
            case "invalid_request_error" -> "invalid_request_error";
            default -> "server_error";
        };
    }

    /** The Responses API's error answer: {@code {"error":{"message","type","param","code"}}}. */
    static AdapterResponse openAiError(int status, String message) {
        var error = new LinkedHashMap<String, Object>();
        error.put("message", message);
        error.put("type", openAiType(status));
        error.put("param", null);
        error.put("code", openAiCode(status, message));
        return AdapterResponse.json(status, Json.encode(Map.of("error", error)));
    }

    /** The Messages API's error answer, once a request that is too big is told as Claude Code takes it. */
    static AdapterResponse anthropicError(int status, String code, String message) {
        var failure = clientError(status, code, message);
        return AnthropicErrors.error(failure.status(), anthropicType(failure.status()), failure.message());
    }
}
