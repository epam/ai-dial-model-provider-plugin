package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ResponsesEventStreamTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String MODEL = "my-model";
    private static final String START =
            """
            {"type":"message_start","message":{"id":"msg_01X","type":"message","role":"assistant","model":"claude",\
            "content":[],"stop_reason":null,"stop_sequence":null,\
            "usage":{"input_tokens":10,"output_tokens":1,"cache_read_input_tokens":5,"cache_creation_input_tokens":2}}}""";
    private static final String STOP = "{\"type\":\"message_stop\"}";

    private final ToolNames names = new ToolNames();
    private final List<String> said = new ArrayList<>();
    private ResponsesEventStream writer;

    @BeforeEach
    void setUp() {
        var request = ResponsesJson.parseRequest("{\"model\":\"m\",\"input\":\"hi\"}".getBytes());
        writer = new ResponsesEventStream(
                MODEL,
                ResponsesEcho.of(request),
                names,
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC));
    }

    private List<String> feed(String... events) {
        var emitted = new ArrayList<String>();
        for (var event : events) {
            emitted.addAll(writer.onData(event));
        }
        said.addAll(emitted);
        return emitted;
    }

    private static String blockStart(int index, String block) {
        return "{\"type\":\"content_block_start\",\"index\":%d,\"content_block\":%s}".formatted(index, block);
    }

    private static String delta(int index, String delta) {
        return "{\"type\":\"content_block_delta\",\"index\":%d,\"delta\":%s}".formatted(index, delta);
    }

    private static String textDelta(int index, String text) {
        return delta(index, "{\"type\":\"text_delta\",\"text\":\"%s\"}".formatted(text));
    }

    private static String jsonDelta(int index, String json) {
        return delta(index, "{\"type\":\"input_json_delta\",\"partial_json\":%s}".formatted(quote(json)));
    }

    private static String stop(int index) {
        return "{\"type\":\"content_block_stop\",\"index\":%d}".formatted(index);
    }

    private static String quote(String text) {
        return MAPPER.valueToTree(text).toString();
    }

    private static String messageDelta(String stopReason, String usage) {
        return "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"%s\",\"stop_sequence\":null},\"usage\":%s}"
                .formatted(stopReason, usage);
    }

    private static String endTurn() {
        return messageDelta("end_turn", "{\"output_tokens\":7}");
    }

    private static String text(int index) {
        return blockStart(index, "{\"type\":\"text\",\"text\":\"\",\"citations\":null}");
    }

    private static String toolUse(int index, String input) {
        return blockStart(
                index,
                "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"get_weather\",\"input\":%s,\"caller\":{\"type\":\"direct\"}}"
                        .formatted(input));
    }

    private static JsonNode data(String sse) {
        var lines = sse.lines().toList();
        assertTrue(sse.endsWith("\n\n"), sse);
        try {
            return MAPPER.readTree(lines.get(1).substring("data: ".length()));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> types(List<String> events) {
        return events.stream()
                .map(event -> event.lines().findFirst().orElseThrow().substring("event: ".length()))
                .toList();
    }

    private static List<JsonNode> nodes(List<String> events) {
        return events.stream().map(ResponsesEventStreamTest::data).toList();
    }

    private static JsonNode last(List<String> events) {
        return data(events.getLast());
    }

    @Test
    void textIsStreamedAsOneMessageItemWithIncreasingSequenceNumbers() {
        feed(START, text(0), textDelta(0, "Hel"), textDelta(0, "lo"), stop(0), endTurn(), STOP);

        assertEquals(
                List.of(
                        "response.created",
                        "response.in_progress",
                        "response.output_item.added",
                        "response.content_part.added",
                        "response.output_text.delta",
                        "response.output_text.delta",
                        "response.output_text.done",
                        "response.content_part.done",
                        "response.output_item.done",
                        "response.completed"),
                types(said));
        var all = nodes(said);
        assertEquals(
                IntStream.range(0, all.size()).boxed().toList(),
                all.stream().map(node -> node.get("sequence_number").asInt()).toList());
        assertEquals("in_progress", all.get(0).at("/response/status").asText());
        assertEquals("msg_01X", all.get(0).at("/response/id").asText());
        assertEquals(0, all.get(0).at("/response/output").size());
        assertEquals("in_progress", all.get(2).at("/item/status").asText());
        assertEquals(0, all.get(2).at("/item/content").size());
        assertEquals("Hel", all.get(4).get("delta").asText());
        assertEquals(0, all.get(4).get("logprobs").size());
        assertEquals("Hello", all.get(6).get("text").asText());
        var item = all.get(8).get("item");
        assertEquals("completed", item.get("status").asText());
        assertEquals("msg_01X_0", item.get("id").asText());
        assertEquals("Hello", item.at("/content/0/text").asText());

        var response = all.getLast().get("response");
        assertEquals("completed", response.get("status").asText());
        assertEquals(MODEL, response.get("model").asText());
        assertEquals(1_700_000_000L, response.get("created_at").asLong());
        assertEquals(item, response.at("/output/0"));
    }

    @Test
    void textToolCallAndTextAreThreeItems() {
        feed(
                START,
                text(0),
                textDelta(0, "a"),
                stop(0),
                toolUse(1, "{}"),
                jsonDelta(1, ""),
                jsonDelta(1, "{\"city\":"),
                jsonDelta(1, "\"Oslo\"}"),
                stop(1),
                text(2),
                textDelta(2, "b"),
                stop(2),
                messageDelta("tool_use", "{\"output_tokens\":7}"),
                STOP);

        var added = nodes(said).stream()
                .filter(node -> node.get("type").asText().equals("response.output_item.added"))
                .toList();
        assertEquals(
                List.of(0, 1, 2),
                added.stream().map(node -> node.get("output_index").asInt()).toList());
        assertEquals("function_call", added.get(1).at("/item/type").asText());
        assertEquals("", added.get(1).at("/item/arguments").asText());
        assertEquals("in_progress", added.get(1).at("/item/status").asText());
        assertEquals("toolu_1", added.get(1).at("/item/call_id").asText());
        var argumentDeltas = nodes(said).stream()
                .filter(node -> node.get("type").asText().equals("response.function_call_arguments.delta"))
                .toList();
        assertEquals(2, argumentDeltas.size());
        assertEquals(1, argumentDeltas.getFirst().get("output_index").asInt());
        var output = last(said).at("/response/output");
        assertEquals(
                List.of("message", "function_call", "message"),
                output.findValuesAsText("type").stream()
                        .filter(type -> !type.equals("output_text"))
                        .toList());
        assertEquals("{\"city\":\"Oslo\"}", output.at("/1/arguments").asText());
        assertEquals("completed", output.at("/1/status").asText());
        assertEquals("b", output.at("/2/content/0/text").asText());
        assertEquals("msg_01X_2", output.at("/2/id").asText());
    }

    @Test
    void secondTextBlockIsNewItemNotSecondPart() {
        feed(START, text(0), textDelta(0, "a"), stop(0), text(1), textDelta(1, "b"), stop(1), endTurn(), STOP);

        var output = last(said).at("/response/output");
        assertEquals(2, output.size());
        assertEquals(1, output.at("/0/content").size());
        assertEquals(1, output.at("/1/content").size());
    }

    @Test
    void nothingIsSaidBeforeResponseCreated() {
        assertEquals(List.of(), writer.onHeartbeat());
        assertEquals(List.of(), writer.onData("{\"type\":\"ping\"}"));
        assertEquals(List.of(), feed(text(0), textDelta(0, "lost"), stop(0)));
        assertEquals(List.of("response.created", "response.in_progress"), types(feed(START)));
    }

    @Test
    void pingAndHeartbeatAfterResponseCreatedAreComments() {
        feed(START);

        assertEquals(List.of(": ping\n\n"), writer.onHeartbeat());
        assertEquals(List.of(": ping\n\n"), writer.onData("{\"type\":\"ping\"}"));
    }

    @Test
    void thinkingCarriesItsWrapperOnlyInTheDoneItem() {
        feed(
                START,
                blockStart(0, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}"),
                delta(0, "{\"type\":\"thinking_delta\",\"thinking\":\"hm\"}"),
                delta(0, "{\"type\":\"thinking_delta\",\"thinking\":\"m\"}"));
        var signature = feed(delta(0, "{\"type\":\"signature_delta\",\"signature\":\"SIG\"}"));
        assertEquals(List.of(), signature);
        feed(stop(0), endTurn(), STOP);

        assertEquals(
                List.of(
                        "response.created",
                        "response.in_progress",
                        "response.output_item.added",
                        "response.reasoning_summary_part.added",
                        "response.reasoning_summary_text.delta",
                        "response.reasoning_summary_text.delta",
                        "response.reasoning_summary_text.done",
                        "response.reasoning_summary_part.done",
                        "response.output_item.done",
                        "response.completed"),
                types(said));
        var all = nodes(said);
        assertFalse(all.get(2).get("item").has("encrypted_content"));
        assertEquals("hmm", all.get(6).get("text").asText());
        var item = all.get(8).get("item");
        assertEquals("rs_01X_0", item.get("id").asText());
        assertEquals("hmm", item.at("/summary/0/text").asText());
        assertEquals(
                MessagesReasoningWrapper.signed(MODEL, "hmm", "SIG"),
                MessagesReasoningWrapper.decode(item.get("encrypted_content").asText(), MODEL)
                        .orElseThrow());
    }

    @Test
    void thinkingWithoutTextButWithSignatureIsStillReasoningItem() {
        feed(
                START,
                blockStart(0, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}"),
                delta(0, "{\"type\":\"signature_delta\",\"signature\":\"SIG\"}"),
                stop(0));

        var item = data(said.getLast()).get("item");
        assertEquals(0, item.get("summary").size());
        assertEquals(
                MessagesReasoningWrapper.signed(MODEL, "", "SIG"),
                MessagesReasoningWrapper.decode(item.get("encrypted_content").asText(), MODEL)
                        .orElseThrow());
    }

    @Test
    void redactedThinkingIsAddedAndDoneAtOnce() {
        var events = feed(START, blockStart(0, "{\"type\":\"redacted_thinking\",\"data\":\"DATA\"}"), stop(0));

        assertEquals(
                List.of(
                        "response.created",
                        "response.in_progress",
                        "response.output_item.added",
                        "response.output_item.done"),
                types(events));
        var item = data(events.getLast()).get("item");
        assertEquals(
                MessagesReasoningWrapper.redacted(MODEL, "DATA"),
                MessagesReasoningWrapper.decode(item.get("encrypted_content").asText(), MODEL)
                        .orElseThrow());
        assertFalse(data(events.get(2)).get("item").has("encrypted_content"));
    }

    @Test
    void toolCallWithoutArgumentsEndsWithEmptyObject() {
        feed(START, toolUse(0, "{}"), stop(0));

        var done = nodes(said).stream()
                .filter(node -> node.get("type").asText().equals("response.function_call_arguments.done"))
                .findFirst()
                .orElseThrow();
        assertEquals("{}", done.get("arguments").asText());
        assertEquals("{}", data(said.getLast()).at("/item/arguments").asText());
    }

    @Test
    void toolCallWhoseStartCarriesTheInputUsesItAsArguments() {
        feed(START, toolUse(0, "{\"city\":\"Oslo\"}"), stop(0));

        assertEquals(
                "{\"city\":\"Oslo\"}",
                data(said.getLast()).at("/item/arguments").asText());
    }

    @Test
    void namespaceOfToolCallIsRestored() {
        var upstream = names.toMessages("weather", "get_weather");
        feed(
                START,
                blockStart(
                        0,
                        "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"%s\",\"input\":{},\"caller\":{\"type\":\"direct\"}}"
                                .formatted(upstream)),
                stop(0));

        var item = data(said.getLast()).get("item");
        assertEquals("get_weather", item.get("name").asText());
        assertEquals("weather", item.get("namespace").asText());
    }

    @Test
    void webSearchUseAndResultAreOneItem() {
        feed(
                START,
                blockStart(
                        0,
                        "{\"type\":\"server_tool_use\",\"id\":\"srvtoolu_1\",\"name\":\"web_search\",\"input\":{},\"caller\":{\"type\":\"direct\"}}"),
                jsonDelta(0, "{\"query\":"),
                jsonDelta(0, "\"cats\"}"),
                stop(0));
        assertEquals(
                List.of(
                        "response.created",
                        "response.in_progress",
                        "response.output_item.added",
                        "response.web_search_call.in_progress",
                        "response.web_search_call.searching"),
                types(said));
        var result = feed(
                blockStart(
                        1,
                        "{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"srvtoolu_1\",\"caller\":{\"type\":\"direct\"},"
                                + "\"content\":[{\"type\":\"web_search_result\",\"url\":\"https://a.example\",\"title\":\"A\","
                                + "\"encrypted_content\":\"x\",\"page_age\":null}]}"),
                stop(1),
                text(2),
                textDelta(2, "Cats"),
                stop(2),
                endTurn(),
                STOP);

        assertEquals(
                List.of("response.web_search_call.completed", "response.output_item.done"),
                types(result).subList(0, 2));
        var item = data(result.get(1)).get("item");
        assertEquals("web_search_call", item.get("type").asText());
        assertEquals("completed", item.get("status").asText());
        assertEquals("cats", item.at("/action/query").asText());
        assertEquals("https://a.example", item.at("/action/sources/0/url").asText());
        var output = last(said).at("/response/output");
        assertEquals(2, output.size());
        assertEquals(item, output.get(0));
        assertEquals(1, data(result.get(2)).get("output_index").asInt());
    }

    @Test
    void citationOfTextIsAnnotatedWithTheTextLengthAtTheEnd() {
        feed(
                START,
                text(0),
                textDelta(0, "Cats"),
                delta(
                        0,
                        "{\"type\":\"citations_delta\",\"citation\":{\"type\":\"web_search_result_location\","
                                + "\"url\":\"https://a.example\",\"title\":\"A\",\"cited_text\":\"c\",\"encrypted_index\":\"e\"}}"),
                textDelta(0, " rule"),
                stop(0));

        var annotationAdded = nodes(said).stream()
                .filter(node -> node.get("type").asText().equals("response.output_text.annotation.added"))
                .findFirst()
                .orElseThrow();
        assertEquals(0, annotationAdded.get("annotation_index").asInt());
        assertEquals("url_citation", annotationAdded.at("/annotation/type").asText());
        assertEquals("https://a.example", annotationAdded.at("/annotation/url").asText());
        var annotation = data(said.getLast()).at("/item/content/0/annotations/0");
        assertEquals("https://a.example", annotation.get("url").asText());
        assertEquals(0, annotation.get("start_index").asInt());
        assertEquals("Cats rule".length(), annotation.get("end_index").asInt());
    }

    @Test
    void usageOfMessageDeltaIsMergedOverTheStartUsage() {
        feed(
                START,
                messageDelta(
                        "end_turn",
                        "{\"output_tokens\":42,\"output_tokens_details\":{\"thinking_tokens\":9},\"cache_read_input_tokens\":6}"),
                STOP);

        var usage = last(said).at("/response/usage");
        assertEquals(10 + 6 + 2, usage.get("input_tokens").asInt());
        assertEquals(6, usage.at("/input_tokens_details/cached_tokens").asInt());
        assertEquals(2, usage.at("/input_tokens_details/cache_write_tokens").asInt());
        assertEquals(42, usage.get("output_tokens").asInt());
        assertEquals(9, usage.at("/output_tokens_details/reasoning_tokens").asInt());
        assertEquals(18 + 42, usage.get("total_tokens").asInt());
    }

    @ParameterizedTest
    @CsvSource({
        "end_turn,response.completed,",
        "stop_sequence,response.completed,",
        "tool_use,response.completed,",
        "something_new,response.completed,",
        "max_tokens,response.incomplete,max_output_tokens",
        "model_context_window_exceeded,response.incomplete,max_output_tokens",
        "pause_turn,response.incomplete,max_output_tokens",
        "refusal,response.incomplete,content_filter"
    })
    void stopReasonDecidesTheTerminalEvent(String stopReason, String terminal, String reason) {
        feed(START, text(0), textDelta(0, "x"), messageDelta(stopReason, "{\"output_tokens\":1}"), STOP);

        assertEquals(terminal, types(said).getLast());
        var response = last(said).get("response");
        if (reason == null) {
            assertEquals("completed", response.get("status").asText());
            assertTrue(response.get("incomplete_details").isNull());
        } else {
            assertEquals("incomplete", response.get("status").asText());
            assertEquals(reason, response.at("/incomplete_details/reason").asText());
            assertEquals("x", response.at("/output/0/content/0/text").asText());
        }
    }

    @Test
    void openBlocksAreClosedByMessageStop() {
        feed(START, text(0), textDelta(0, "cut"), endTurn(), STOP);

        assertEquals(
                List.of(
                        "response.output_text.done",
                        "response.content_part.done",
                        "response.output_item.done",
                        "response.completed"),
                types(said).subList(types(said).size() - 4, types(said).size()));
    }

    @Test
    void errorEventIsOneFailedResponseWithThePartialOutputThenSilence() {
        feed(
                START,
                text(0),
                textDelta(0, "partial"),
                "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}");

        assertEquals("response.failed", types(said).getLast());
        var response = last(said).get("response");
        assertEquals("failed", response.get("status").asText());
        assertEquals("server_error", response.at("/error/code").asText());
        assertEquals("Overloaded", response.at("/error/message").asText());
        assertEquals("partial", response.at("/output/0/content/0/text").asText());
        assertEquals(
                1,
                types(said).stream()
                        .filter(type -> type.equals("response.failed"))
                        .count());
        assertSilent();
    }

    @Test
    void rateLimitErrorKeepsItsCode() {
        feed(START, "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"Slow down\"}}");

        assertEquals(
                "rate_limit_exceeded", last(said).at("/response/error/code").asText());
    }

    @Test
    void errorEventWithoutTypeOrMessageIsAnApiError() {
        feed(START, "{\"type\":\"error\",\"error\":\"boom\"}");

        assertEquals("response.failed", types(said).getLast());
        assertEquals("server_error", last(said).at("/response/error/code").asText());
        assertEquals(
                "The Messages API has failed",
                last(said).at("/response/error/message").asText());
    }

    @Test
    void endWithoutMessageStopIsFailed() {
        feed(START, text(0));
        said.addAll(writer.onEnd());

        var response = last(said).get("response");
        assertEquals("response.failed", types(said).getLast());
        assertEquals("server_error", response.at("/error/code").asText());
        assertEquals(
                "The Messages API stream ended before the message completed",
                response.at("/error/message").asText());
        assertSilent();
    }

    @Test
    void failureOfTheStreamIsFailedAndNeverTellsTheCause() {
        feed(START);
        said.addAll(writer.onFailure(new IllegalStateException("secret detail")));

        assertEquals("response.failed", types(said).getLast());
        assertEquals(
                "Internal server error",
                last(said).at("/response/error/message").asText());
        assertFalse(said.getLast().contains("secret detail"));
        assertSilent();
    }

    @Test
    void endBeforeMessageStartStillStartsWithResponseCreated() {
        said.addAll(writer.onEnd());

        assertEquals(List.of("response.created", "response.in_progress", "response.failed"), types(said));
        assertEquals(2, last(said).get("sequence_number").asInt());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "not json",
                "[]",
                "{\"index\":0}",
                "{\"type\":\"content_block_start\"}",
                "{\"type\":\"content_block_delta\",\"index\":\"zero\",\"delta\":{\"type\":\"text_delta\",\"text\":\"x\"}}"
            })
    void unreadableDataIsFailed(String data) {
        feed(START);
        said.addAll(writer.onData(data));

        assertEquals("response.failed", types(said).getLast());
        assertEquals(
                "Internal server error",
                last(said).at("/response/error/message").asText());
        assertSilent();
    }

    @Test
    void unreadableUsageOfTheFinalEventsEndsWithExactlyOneTerminalEvent() {
        feed(
                START,
                text(0),
                textDelta(0, "x"),
                messageDelta("end_turn", "{\"output_tokens\":1,\"input_tokens\":\"many\"}"),
                STOP);

        var terminals = types(said).stream()
                .filter(type -> type.equals("response.completed")
                        || type.equals("response.failed")
                        || type.equals("response.incomplete"))
                .toList();
        assertEquals(List.of("response.failed"), terminals);
        assertEquals("response.failed", types(said).getLast());
        assertEquals("x", last(said).at("/response/output/0/content/0/text").asText());
        assertSilent();
    }

    @Test
    void nothingIsSaidAfterTheTerminalEvent() {
        feed(START, endTurn(), STOP);

        assertSilent();
    }

    @Test
    void unknownEventAndUnsupportedBlockAreDroppedWithoutGap() {
        var dropped = feed(
                START,
                "{\"type\":\"something_new\"}",
                blockStart(
                        0,
                        "{\"type\":\"mcp_tool_use\",\"id\":\"m\",\"name\":\"n\",\"server_name\":\"s\",\"input\":{}}"),
                jsonDelta(0, "{}"),
                stop(0),
                text(1),
                textDelta(1, "x"),
                stop(1));

        assertEquals(
                0,
                nodes(dropped).stream()
                        .filter(node -> node.get("type").asText().equals("response.output_item.added"))
                        .findFirst()
                        .orElseThrow()
                        .get("output_index")
                        .asInt());
        assertEquals(
                List.of(
                        "response.created",
                        "response.in_progress",
                        "response.output_item.added",
                        "response.content_part.added",
                        "response.output_text.delta",
                        "response.output_text.done",
                        "response.content_part.done",
                        "response.output_item.done"),
                types(dropped));
    }

    private void assertSilent() {
        assertEquals(List.of(), writer.onHeartbeat());
        assertEquals(List.of(), writer.onData(START));
        assertEquals(List.of(), writer.onData("not json"));
        assertEquals(List.of(), writer.onData("{\"type\":\"ping\"}"));
        assertEquals(List.of(), writer.onEnd());
        assertEquals(List.of(), writer.onFailure(new IllegalStateException("late")));
    }
}
