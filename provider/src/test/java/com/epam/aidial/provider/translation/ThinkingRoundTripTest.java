package com.epam.aidial.provider.translation;

import static com.epam.aidial.provider.testing.MockUpstream.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.api.AdapterResponse;
import com.epam.aidial.provider.api.Body;
import com.epam.aidial.provider.api.Handler;
import com.epam.aidial.provider.testing.Requests;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Thinking continuity is a property of two requests, which one HTTP case cannot express: the answer carries the
 * thinking through both translators, wrapped by each, and the client's next request, which sends the answer back, must
 * make the upstream receive the thinking it produced, text and signature as they were, in front of the tool call it
 * is followed by.
 */
class ThinkingRoundTripTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1000), ZoneOffset.UTC);
    private static final String MESSAGES_PATH = "/anthropic/v1/messages";
    private static final String RESPONSES_PATH = "/openai/v1/responses";

    private static final String MESSAGES_FIRST_REQUEST =
            """
            {"model": "claude-x", "max_tokens": 1000, "thinking": {"type": "adaptive"},
             "tools": [{"name": "get_weather", "input_schema": {"type": "object", "properties": {}}}],
             "messages": [{"role": "user", "content": "weather?"}]}""";

    private static final String RESPONSES_FIRST_REQUEST =
            """
            {"model": "claude-x", "max_output_tokens": 1000, "reasoning": {"effort": "high", "summary": "auto"},
             "tools": [{"type": "function", "name": "get_weather", "parameters": {"type": "object", "properties": {}}}],
             "input": "weather?"}""";

    /** The upstream: records the requests, answers each with the next of its answers. */
    private static final class Upstream implements Handler {

        private final ArrayDeque<String> answers = new ArrayDeque<>();
        private final List<JsonNode> requests = new ArrayList<>();

        Upstream answering(String... bodies) {
            answers.addAll(List.of(bodies));
            return this;
        }

        @Override
        public Future<AdapterResponse> handle(AdapterRequest request) {
            requests.add(parse(request.body().toString()));
            return Future.succeededFuture(AdapterResponse.json(200, answers.remove()));
        }

        JsonNode request(int index) {
            return requests.get(index);
        }
    }

    private static Handler clientOfMessages(Upstream messagesUpstream) {
        return MessagesOverResponses.withOwnUpstream(responses ->
                ResponsesOverMessages.withOwnUpstream(messagesUpstream, CLOCK).handle(responses));
    }

    private static Handler clientOfResponses(Upstream responsesUpstream) {
        return ResponsesOverMessages.withOwnUpstream(
                messages ->
                        MessagesOverResponses.withOwnUpstream(responsesUpstream).handle(messages),
                CLOCK);
    }

    private static JsonNode send(Handler client, String path, String deployment, String body) throws Exception {
        var headers = MultiMap.caseInsensitiveMultiMap()
                .set("X-DIAL-DEPLOYMENT-ID", deployment)
                .set("Content-Type", "application/json");
        var request = Requests.of(
                HttpMethod.POST,
                path,
                null,
                headers,
                Buffer.buffer(body),
                Promise.<Void>promise().future());
        var answer = await(client.handle(request));
        assertEquals(200, answer.status(), "the answer");
        return parse(((Body.Bytes) answer.body()).buffer().toString());
    }

    private static JsonNode parse(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String messagesAnswer(String thinkingBlock) {
        return """
                {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-x",
                 "content": [%s, {"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"city": "Paris"}}],
                 "stop_reason": "tool_use", "stop_sequence": null,
                 "usage": {"input_tokens": 10, "output_tokens": 5}}"""
                .formatted(thinkingBlock);
    }

    private static String responsesAnswer(String reasoningItem) {
        return """
                {"id": "resp_1", "object": "response", "status": "completed", "model": "claude-x",
                 "output": [%s, {"type": "function_call", "id": "fc_1", "call_id": "call_1", "name": "get_weather",
                                 "arguments": "{\\"city\\": \\"Paris\\"}", "status": "completed"}],
                 "usage": {"input_tokens": 10, "output_tokens": 5, "total_tokens": 15,
                           "input_tokens_details": {"cached_tokens": 0, "cache_write_tokens": 0}, "output_tokens_details": {"reasoning_tokens": 0}}}"""
                .formatted(reasoningItem);
    }

    private static String messagesNextRequest(JsonNode firstAnswer) {
        return """
                {"model": "claude-x", "max_tokens": 1000, "thinking": {"type": "adaptive"},
                 "tools": [{"name": "get_weather", "input_schema": {"type": "object", "properties": {}}}],
                 "messages": [{"role": "user", "content": "weather?"},
                              {"role": "assistant", "content": %s},
                              {"role": "user", "content": [{"type": "tool_result", "tool_use_id": "toolu_1", "content": "sunny"}]}]}"""
                .formatted(firstAnswer.get("content"));
    }

    private static String responsesNextRequest(JsonNode firstAnswer) {
        return """
                {"model": "claude-x", "max_output_tokens": 1000, "reasoning": {"effort": "high", "summary": "auto"},
                 "tools": [{"type": "function", "name": "get_weather", "parameters": {"type": "object", "properties": {}}}],
                 "input": [{"role": "user", "content": "weather?"}, %s,
                           {"type": "function_call_output", "call_id": "call_1", "output": "sunny"}]}"""
                .formatted(items(firstAnswer.get("output")));
    }

    private static String items(JsonNode output) {
        var joined = new ArrayList<String>();
        output.forEach(item -> joined.add(item.toString()));
        return String.join(", ", joined);
    }

    @Test
    void thinkingBlockOfTheUpstreamIsReplayedToItInFrontOfTheToolUse() throws Exception {
        var upstream = new Upstream()
                .answering(
                        messagesAnswer(
                                """
                                {"type": "thinking", "thinking": "hmm", "signature": "SIG"}"""),
                        textAnswerOfMessages());
        var client = clientOfMessages(upstream);

        var first = send(client, MESSAGES_PATH, "claude-dep", MESSAGES_FIRST_REQUEST);

        var thinking = first.at("/content/0");
        assertEquals("thinking", thinking.get("type").asText());
        assertEquals("hmm", thinking.get("thinking").asText());
        assertTrue(thinking.get("signature").asText().contains("\"interface\":\"openaiResponses\""));
        assertEquals("tool_use", first.at("/content/1/type").asText());

        send(client, MESSAGES_PATH, "claude-dep", messagesNextRequest(first));

        var assistant = upstream.request(1).at("/messages/1/content");
        assertEquals(
                parse("""
                        {"type": "thinking", "thinking": "hmm", "signature": "SIG"}"""),
                assistant.get(0));
        assertEquals("tool_use", assistant.get(1).get("type").asText());
        assertEquals("toolu_1", assistant.get(1).get("id").asText());
        assertEquals("adaptive", upstream.request(1).at("/thinking/type").asText());
    }

    @Test
    void redactedThinkingBlockOfTheUpstreamIsReplayedToIt() throws Exception {
        var upstream = new Upstream()
                .answering(
                        messagesAnswer(
                                """
                                {"type": "redacted_thinking", "data": "DATA"}"""),
                        textAnswerOfMessages());
        var client = clientOfMessages(upstream);

        var first = send(client, MESSAGES_PATH, "claude-dep", MESSAGES_FIRST_REQUEST);
        assertEquals("redacted_thinking", first.at("/content/0/type").asText());
        send(client, MESSAGES_PATH, "claude-dep", messagesNextRequest(first));

        assertEquals(
                parse("""
                        {"type": "redacted_thinking", "data": "DATA"}"""),
                upstream.request(1).at("/messages/1/content/0"));
    }

    @Test
    void reasoningItemOfTheUpstreamIsReplayedToItInFrontOfTheFunctionCall() throws Exception {
        var upstream = new Upstream()
                .answering(
                        responsesAnswer(
                                """
                                {"type": "reasoning", "id": "rs_1", "summary": [{"type": "summary_text", "text": "hmm"}],
                                 "encrypted_content": "ENC", "status": "completed"}"""),
                        textAnswerOfResponses());
        var client = clientOfResponses(upstream);

        var first = send(client, RESPONSES_PATH, "claude-dep", RESPONSES_FIRST_REQUEST);

        var reasoning = first.at("/output/0");
        assertEquals("reasoning", reasoning.get("type").asText());
        assertEquals("hmm", reasoning.at("/summary/0/text").asText());
        assertTrue(reasoning.get("encrypted_content").asText().contains("\"interface\":\"anthropicMessages\""));
        assertEquals("function_call", first.at("/output/1/type").asText());

        send(client, RESPONSES_PATH, "claude-dep", responsesNextRequest(first));

        var input = upstream.request(1).get("input");
        var replayed = input.get(1);
        assertEquals("reasoning", replayed.get("type").asText());
        assertEquals("rs_1", replayed.get("id").asText());
        assertEquals("ENC", replayed.get("encrypted_content").asText());
        assertEquals("hmm", replayed.at("/summary/0/text").asText());
        assertEquals("function_call", input.get(2).get("type").asText());
        assertEquals("call_1", input.get(2).get("call_id").asText());
    }

    @Test
    void thinkingOfAnotherDeploymentIsNotReplayed() throws Exception {
        var upstream = new Upstream()
                .answering(
                        messagesAnswer(
                                """
                                {"type": "thinking", "thinking": "hmm", "signature": "SIG"}"""),
                        textAnswerOfMessages());
        var client = clientOfMessages(upstream);

        var first = send(client, MESSAGES_PATH, "claude-dep", MESSAGES_FIRST_REQUEST);
        send(client, MESSAGES_PATH, "another-dep", messagesNextRequest(first));

        var assistant = upstream.request(1).at("/messages/1/content");
        assertEquals("tool_use", assistant.get(0).get("type").asText());
        assertFalse(upstream.request(1).toString().contains("SIG"));
        assertFalse(upstream.request(1).has("thinking"), "thinking is off when the loop has no thinking to continue");
    }

    private static String textAnswerOfMessages() {
        return """
                {"id": "msg_2", "type": "message", "role": "assistant", "model": "claude-x",
                 "content": [{"type": "text", "text": "Sunny"}], "stop_reason": "end_turn", "stop_sequence": null,
                 "usage": {"input_tokens": 10, "output_tokens": 1}}""";
    }

    private static String textAnswerOfResponses() {
        return """
                {"id": "resp_2", "object": "response", "status": "completed", "model": "claude-x",
                 "output": [{"type": "message", "id": "msg_2", "role": "assistant", "status": "completed",
                             "content": [{"type": "output_text", "text": "Sunny", "annotations": []}]}],
                 "usage": {"input_tokens": 10, "output_tokens": 1, "total_tokens": 11,
                           "input_tokens_details": {"cached_tokens": 0, "cache_write_tokens": 0}, "output_tokens_details": {"reasoning_tokens": 0}}}""";
    }
}
