package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonField;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.messages.CitationsDelta;
import com.anthropic.models.messages.InputJsonDelta;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageDeltaUsage;
import com.anthropic.models.messages.RawContentBlockDelta;
import com.anthropic.models.messages.RawContentBlockDeltaEvent;
import com.anthropic.models.messages.RawContentBlockStartEvent;
import com.anthropic.models.messages.RawMessageDeltaEvent;
import com.anthropic.models.messages.RawMessageStartEvent;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.ServerToolUseBlock;
import com.anthropic.models.messages.SignatureDelta;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextDelta;
import com.anthropic.models.messages.ThinkingDelta;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.anthropic.models.messages.WebSearchResultBlock;
import com.anthropic.models.messages.WebSearchToolResultBlock;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseCompletedEvent;
import com.openai.models.responses.ResponseContentPartAddedEvent;
import com.openai.models.responses.ResponseContentPartDoneEvent;
import com.openai.models.responses.ResponseCreatedEvent;
import com.openai.models.responses.ResponseError;
import com.openai.models.responses.ResponseFailedEvent;
import com.openai.models.responses.ResponseFunctionCallArgumentsDeltaEvent;
import com.openai.models.responses.ResponseFunctionCallArgumentsDoneEvent;
import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseFunctionWebSearch;
import com.openai.models.responses.ResponseInProgressEvent;
import com.openai.models.responses.ResponseIncompleteEvent;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseOutputItemAddedEvent;
import com.openai.models.responses.ResponseOutputItemDoneEvent;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputText;
import com.openai.models.responses.ResponseOutputTextAnnotationAddedEvent;
import com.openai.models.responses.ResponseReasoningItem;
import com.openai.models.responses.ResponseReasoningSummaryPartAddedEvent;
import com.openai.models.responses.ResponseReasoningSummaryPartDoneEvent;
import com.openai.models.responses.ResponseReasoningSummaryTextDeltaEvent;
import com.openai.models.responses.ResponseReasoningSummaryTextDoneEvent;
import com.openai.models.responses.ResponseStatus;
import com.openai.models.responses.ResponseStreamEvent;
import com.openai.models.responses.ResponseTextDeltaEvent;
import com.openai.models.responses.ResponseTextDoneEvent;
import com.openai.models.responses.ResponseWebSearchCallCompletedEvent;
import com.openai.models.responses.ResponseWebSearchCallInProgressEvent;
import com.openai.models.responses.ResponseWebSearchCallSearchingEvent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongFunction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A stream of Messages API events as a stream of Responses API events:
 * the mirror of {@link MessagesEventStream}, a state
 * machine that is told each event and answers with the SSE text to send. Each content block that is kept is an output
 * item, numbered in the order it opens; the one {@code web_search_call} item a {@code server_tool_use} and its {@code
 * web_search_tool_result} make is open until the result arrives. After the terminal event, which carries the whole
 * response, or the failure that stands in for it, nothing more is said. Pure: no I/O and no Vert.x.
 *
 * <p>Nothing is said before {@code response.created}, which {@code message_start} causes; a stream that fails before
 * it gets one all the same, as the first event of a response must be it.
 */
final class ResponsesEventStream implements EventTranslator {

    private static final Logger log = LoggerFactory.getLogger(ResponsesEventStream.class);

    private static final String INTERNAL_ERROR = "Internal server error";
    private static final String UNEXPECTED_END = "The Messages API stream ended before the message completed";

    private final String model;
    private final ResponsesEcho echo;
    private final ToolNames names;
    private final Clock clock;
    /** The SSE text said by the event being told, which {@link #drain} hands over. */
    private final List<String> out = new ArrayList<>();

    private final List<Block> items = new ArrayList<>();
    private final Map<Long, Block> open = new HashMap<>();
    private final Map<String, WebSearchItem> searches = new HashMap<>();
    private final Set<String> warned = new HashSet<>();
    private long sequence;
    private boolean started;
    private boolean terminated;
    private String messageId = "";
    private ResponsesItemIds ids = new ResponsesItemIds("");
    private long createdAt;
    private Usage startUsage = noUsage();
    private @Nullable StopReason stopReason;
    private @Nullable MessageDeltaUsage deltaUsage;

    ResponsesEventStream(String model, ResponsesEcho echo, ToolNames names, Clock clock) {
        this.model = model;
        this.echo = echo;
        this.names = names;
        this.clock = clock;
    }

    @Override
    public List<String> onHeartbeat() {
        ping();
        return drain();
    }

    @Override
    public List<String> onData(String data) {
        if (terminated) {
            return List.of();
        }
        try {
            MessagesJson.parseEvent(data).accept(new Events());
        } catch (UpstreamResponseException | AnthropicInvalidDataException e) {
            log.error("The Messages API stream holds what is not a Messages API event: {}", e.getMessage());
            fail(ResponseError.Code.SERVER_ERROR, INTERNAL_ERROR);
        } catch (RuntimeException e) {
            log.error("A Messages API event could not be translated", e);
            fail(ResponseError.Code.SERVER_ERROR, INTERNAL_ERROR);
        }
        return drain();
    }

    @Override
    public List<String> onEnd() {
        if (!terminated) {
            log.warn("The Messages API stream ended without message_stop");
            fail(ResponseError.Code.SERVER_ERROR, UNEXPECTED_END);
        }
        return drain();
    }

    @Override
    public List<String> onFailure(Throwable cause) {
        if (!terminated) {
            log.error("The Messages API stream failed", cause);
            fail(ResponseError.Code.SERVER_ERROR, INTERNAL_ERROR);
        }
        return drain();
    }

    private void ping() {
        if (started && !terminated) {
            out.add(": ping\n\n");
        }
    }

    private List<String> drain() {
        var events = List.copyOf(out);
        out.clear();
        return events;
    }

    private final class Events implements RawMessageStreamEvent.Visitor<Void> {

        @Override
        public Void visitMessageStart(RawMessageStartEvent event) {
            if (started) {
                log.debug("Ignoring a second message_start");
            } else {
                var message = event.message();
                start(message.id(), startUsageOf(message));
            }
            return null;
        }

        @Override
        public Void visitContentBlockStart(RawContentBlockStartEvent event) {
            if (isStarted("content_block_start")) {
                blockStart(event);
            }
            return null;
        }

        @Override
        public Void visitContentBlockDelta(RawContentBlockDeltaEvent event) {
            if (isStarted("content_block_delta")) {
                blockDelta(event);
            }
            return null;
        }

        @Override
        public Void visitContentBlockStop(com.anthropic.models.messages.RawContentBlockStopEvent event) {
            if (isStarted("content_block_stop")) {
                var block = open.remove(event.index());
                if (block != null) {
                    block.close();
                }
            }
            return null;
        }

        @Override
        public Void visitMessageDelta(RawMessageDeltaEvent event) {
            if (isStarted("message_delta")) {
                stopReason = event.delta().stopReason().orElse(stopReason);
                deltaUsage = event._usage()
                        .asKnown()
                        .filter(usage -> usage._outputTokens().asKnown().isPresent())
                        .orElse(deltaUsage);
            }
            return null;
        }

        @Override
        public Void visitMessageStop(com.anthropic.models.messages.RawMessageStopEvent event) {
            if (isStarted("message_stop")) {
                messageStop();
            }
            return null;
        }

        @Override
        public Void unknown(@Nullable JsonValue json) {
            var type = json == null ? "(none)" : MessagesJson.getType(json);
            switch (type) {
                case "ping" -> ping();
                case "error" -> upstreamError(json);
                case "(none)" -> {
                    log.error("The Messages API stream holds an event without a type");
                    fail(ResponseError.Code.SERVER_ERROR, INTERNAL_ERROR);
                }
                default -> dropped("event " + type);
            }
            return null;
        }
    }

    private boolean isStarted(String event) {
        if (!started) {
            dropped(event + " before message_start");
        }
        return started;
    }

    private void dropped(String what) {
        if (warned.add(what)) {
            log.warn("Dropping an unsupported Messages API {}", what);
        }
    }

    private static Usage startUsageOf(Message message) {
        return message._usage()
                .asKnown()
                .filter(usage -> usage._inputTokens().asKnown().isPresent()
                        && usage._outputTokens().asKnown().isPresent())
                .orElseGet(ResponsesEventStream::noUsage);
    }

    private static Usage noUsage() {
        return UsageTranslator.usageBuilder()
                .inputTokens(0)
                .outputTokens(0)
                .cacheReadInputTokens(Optional.empty())
                .cacheCreationInputTokens(Optional.empty())
                .outputTokensDetails(Optional.empty())
                .serverToolUse(Optional.empty())
                .build();
    }

    private void start(String id, Usage usage) {
        messageId = id;
        ids = new ResponsesItemIds(id);
        startUsage = usage;
        createdAt = clock.instant().getEpochSecond();
        started = true;
        var response = response(ResponseStatus.IN_PROGRESS, List.of()).build();
        emit(
                "response.created",
                seq -> ResponseStreamEvent.ofCreated(ResponseCreatedEvent.builder()
                        .sequenceNumber(seq)
                        .response(response)
                        .build()));
        emit(
                "response.in_progress",
                seq -> ResponseStreamEvent.ofInProgress(ResponseInProgressEvent.builder()
                        .sequenceNumber(seq)
                        .response(response)
                        .build()));
    }

    private Response.Builder response(ResponseStatus status, List<ResponseOutputItem> output) {
        return echo.response(messageId, model, createdAt).status(status).output(output);
    }

    private void blockStart(RawContentBlockStartEvent event) {
        var block = event.contentBlock();
        var index = event.index();
        if (block.isText()) {
            var item = register(index, new TextItem(items.size()));
            item.text(block.asText()._text().asKnown().orElse(""));
        } else if (block.isThinking()) {
            var thinking = block.asThinking();
            var item = register(index, new ThinkingItem(items.size()));
            item.onThinking(thinking._thinking().asKnown().orElse(""));
            item.onSignature(thinking._signature().asKnown().orElse(""));
        } else if (block.isRedactedThinking()) {
            var item = new RedactedItem(items.size(), block.asRedactedThinking().data());
            items.add(item);
            item.open();
        } else if (block.isToolUse()) {
            register(index, new FunctionItem(items.size(), block.asToolUse()));
        } else if (block.isServerToolUse() && isWebSearch(block.asServerToolUse())) {
            var use = block.asServerToolUse();
            var item = register(index, new WebSearchItem(items.size(), use));
            searches.put(use.id(), item);
        } else if (block.isWebSearchToolResult()) {
            searchResult(block.asWebSearchToolResult());
        } else {
            dropped("content block " + block._json().map(MessagesJson::getType).orElse("(none)"));
        }
    }

    private <B extends Block> B register(long index, B block) {
        items.add(block);
        open.put(index, block);
        block.open();
        return block;
    }

    private static boolean isWebSearch(ServerToolUseBlock use) {
        return use.name().equals(ServerToolUseBlock.Name.WEB_SEARCH);
    }

    private void searchResult(WebSearchToolResultBlock result) {
        var search = searches.remove(result.toolUseId());
        if (search == null) {
            log.debug("Ignoring a web search result of no web search the stream has opened");
            return;
        }
        var content = result.content();
        var failed = content.isError();
        var sources = content.resultBlocks().stream()
                .flatMap(List::stream)
                .map(WebSearchResultBlock::url)
                .toList();
        search.complete(
                sources, failed ? ResponseFunctionWebSearch.Status.FAILED : ResponseFunctionWebSearch.Status.COMPLETED);
    }

    private void blockDelta(RawContentBlockDeltaEvent event) {
        var block = open.get(event.index());
        if (block == null) {
            log.debug("Ignoring a delta of a content block that is not open");
            return;
        }
        event.delta().accept(new Deltas(block));
    }

    private final class Deltas implements RawContentBlockDelta.Visitor<Void> {

        private final Block block;

        Deltas(Block block) {
            this.block = block;
        }

        @Override
        public Void visitText(TextDelta delta) {
            block.text(delta.text());
            return null;
        }

        @Override
        public Void visitInputJson(InputJsonDelta delta) {
            block.onInputJson(delta.partialJson());
            return null;
        }

        @Override
        public Void visitCitations(CitationsDelta delta) {
            var citation = delta.citation();
            if (citation.isWebSearchResultLocation()) {
                var location = citation.asWebSearchResultLocation();
                block.onCitation(location.url(), location.title().orElse(location.url()));
            } else {
                dropped("citation that is not of a web search result");
            }
            return null;
        }

        @Override
        public Void visitThinking(ThinkingDelta delta) {
            block.onThinking(delta.thinking());
            return null;
        }

        @Override
        public Void visitSignature(SignatureDelta delta) {
            block.onSignature(delta.signature());
            return null;
        }

        @Override
        public Void unknown(@Nullable JsonValue json) {
            dropped("delta " + (json == null ? "(none)" : MessagesJson.getType(json)));
            return null;
        }
    }

    private void messageStop() {
        items.forEach(Block::shutdown);
        open.clear();
        searches.clear();
        var usage = UsageTranslator.toResponses(startUsage, Optional.ofNullable(deltaUsage));
        var output = snapshot();
        if (stopReason != null) {
            // a stop reason that is not a string fails the stream here; StopReasons reads it as an unknown one
            stopReason.asString();
        }
        var reason = StopReasons.toResponses(Optional.ofNullable(stopReason));
        if (reason.isPresent()) {
            var response = response(ResponseStatus.INCOMPLETE, output)
                    .usage(usage)
                    .incompleteDetails(Response.IncompleteDetails.builder()
                            .reason(reason.get())
                            .build())
                    .build();
            finish(
                    "response.incomplete",
                    seq -> ResponseStreamEvent.ofIncomplete(ResponseIncompleteEvent.builder()
                            .sequenceNumber(seq)
                            .response(response)
                            .build()));
        } else {
            var response =
                    response(ResponseStatus.COMPLETED, output).usage(usage).build();
            finish(
                    "response.completed",
                    seq -> ResponseStreamEvent.ofCompleted(ResponseCompletedEvent.builder()
                            .sequenceNumber(seq)
                            .response(response)
                            .build()));
        }
    }

    private List<ResponseOutputItem> snapshot() {
        return items.stream().map(Block::item).toList();
    }

    private void upstreamError(JsonValue event) {
        var error = ErrorBodies.of(event);
        var type = error.map(ErrorBodies.Error::type).orElse("api_error");
        var message = error.map(ErrorBodies.Error::message).orElse("The Messages API has failed");
        log.warn("The Messages API stream holds an error: {}: {}", type, message);
        fail(ResponseError.Code.of(ErrorCodes.responsesCodeOfAnthropicType(type)), message);
    }

    private static Optional<JsonValue> member(JsonValue value, String name) {
        JsonField<?> field = value;
        return field.asObject().map(object -> object.get(name));
    }

    /** The failure is told after what was said, so that a client that took the rest has the partial answer. */
    private void fail(ResponseError.Code code, String message) {
        if (terminated) {
            return;
        }
        if (!started) {
            start(UUID.randomUUID().toString(), noUsage());
        }
        try {
            emitFailed(code, message, snapshot());
        } catch (RuntimeException e) {
            log.error("The partial output of a failed message could not be written", e);
            emitFailed(code, message, List.of());
        }
    }

    private void emitFailed(ResponseError.Code code, String message, List<ResponseOutputItem> output) {
        var response = response(ResponseStatus.FAILED, output)
                .error(ResponseError.builder().code(code).message(message).build())
                .build();
        finish(
                "response.failed",
                seq -> ResponseStreamEvent.ofFailed(ResponseFailedEvent.builder()
                        .sequenceNumber(seq)
                        .response(response)
                        .build()));
    }

    /** The stream is over only once the terminal event is built: if it cannot be, the failure still ends it. */
    private void finish(String type, LongFunction<ResponseStreamEvent> event) {
        emit(type, event);
        terminated = true;
    }

    private void emit(String type, LongFunction<ResponseStreamEvent> event) {
        var json = ResponsesJson.toString(event.apply(sequence));
        out.add("event: " + type + "\ndata: " + json + "\n\n");
        sequence++;
    }

    private abstract class Block {

        final int outputIndex;
        final String id;
        boolean done;

        Block(int outputIndex, String id) {
            this.outputIndex = outputIndex;
            this.id = id;
        }

        abstract ResponseOutputItem item();

        abstract void open();

        abstract void close();

        void shutdown() {
            if (!done) {
                close();
            }
        }

        void text(String text) {
            ignored("text");
        }

        void onInputJson(String json) {
            ignored("input_json");
        }

        void onCitation(String url, String title) {
            ignored("citation");
        }

        void onThinking(String thinking) {
            ignored("thinking");
        }

        void onSignature(String signature) {
            ignored("signature");
        }

        private void ignored(String delta) {
            log.debug("Ignoring a {} delta of a {} item", delta, getClass().getSimpleName());
        }

        void emitAdded(ResponseOutputItem item) {
            emit(
                    "response.output_item.added",
                    seq -> ResponseStreamEvent.ofOutputItemAdded(ResponseOutputItemAddedEvent.builder()
                            .sequenceNumber(seq)
                            .outputIndex(outputIndex)
                            .item(item)
                            .build()));
        }

        void emitDone() {
            done = true;
            var item = item();
            emit(
                    "response.output_item.done",
                    seq -> ResponseStreamEvent.ofOutputItemDone(ResponseOutputItemDoneEvent.builder()
                            .sequenceNumber(seq)
                            .outputIndex(outputIndex)
                            .item(item)
                            .build()));
        }
    }

    private final class TextItem extends Block {

        private final StringBuilder text = new StringBuilder();
        private final List<MessagesWebSearchBlocks.Citation> citations = new ArrayList<>();

        TextItem(int outputIndex) {
            super(outputIndex, ids.message(outputIndex));
        }

        @Override
        void open() {
            emitAdded(item());
            emit(
                    "response.content_part.added",
                    seq -> ResponseStreamEvent.ofContentPartAdded(ResponseContentPartAddedEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .contentIndex(0)
                            .part(ResponseContentPartAddedEvent.Part.ofOutputText(
                                    ResponsesOutputItems.text("", List.of())))
                            .build()));
        }

        @Override
        void text(String delta) {
            if (delta.isEmpty()) {
                return;
            }
            text.append(delta);
            emit(
                    "response.output_text.delta",
                    seq -> ResponseStreamEvent.ofOutputTextDelta(ResponseTextDeltaEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .contentIndex(0)
                            .delta(delta)
                            .logprobs(List.of())
                            .build()));
        }

        @Override
        void onCitation(String url, String title) {
            citations.add(new MessagesWebSearchBlocks.Citation(url, title));
            var annotation = ResponsesJson.convert(
                    ResponsesOutputItems.urlCitation(url, title, 0, length()),
                    ResponseOutputTextAnnotationAddedEvent.Annotation.class);
            emit(
                    "response.output_text.annotation.added",
                    seq -> ResponseStreamEvent.ofOutputTextAnnotationAdded(
                            ResponseOutputTextAnnotationAddedEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .contentIndex(0)
                                    .annotationIndex(citations.size() - 1)
                                    .annotation(annotation)
                                    .build()));
        }

        @Override
        void close() {
            var full = text.toString();
            emit(
                    "response.output_text.done",
                    seq -> ResponseStreamEvent.ofOutputTextDone(ResponseTextDoneEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .contentIndex(0)
                            .text(full)
                            .logprobs(List.of())
                            .build()));
            var part = ResponsesOutputItems.text(full, annotations());
            emit(
                    "response.content_part.done",
                    seq -> ResponseStreamEvent.ofContentPartDone(ResponseContentPartDoneEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .contentIndex(0)
                            .part(ResponseContentPartDoneEvent.Part.ofOutputText(part))
                            .build()));
            emitDone();
        }

        @Override
        ResponseOutputItem item() {
            var status = done ? ResponseOutputMessage.Status.COMPLETED : ResponseOutputMessage.Status.IN_PROGRESS;
            if (!done && text.isEmpty()) {
                return ResponseOutputItem.ofMessage(ResponseOutputMessage.builder()
                        .id(id)
                        .status(status)
                        .content(List.of())
                        .build());
            }
            var part = ResponsesOutputItems.text(text.toString(), annotations());
            return ResponseOutputItem.ofMessage(ResponsesOutputItems.message(id, List.of(part), status));
        }

        private int length() {
            return text.codePointCount(0, text.length());
        }

        private List<ResponseOutputText.Annotation> annotations() {
            var end = length();
            return citations.stream()
                    .map(citation -> ResponsesOutputItems.urlCitation(citation.url(), citation.title(), 0, end))
                    .toList();
        }
    }

    private final class ThinkingItem extends Block {

        private final StringBuilder thinking = new StringBuilder();
        private final StringBuilder signature = new StringBuilder();

        ThinkingItem(int outputIndex) {
            super(outputIndex, ids.reasoning(outputIndex));
        }

        @Override
        void open() {
            emitAdded(item());
            emit(
                    "response.reasoning_summary_part.added",
                    seq -> ResponseStreamEvent.ofReasoningSummaryPartAdded(
                            ResponseReasoningSummaryPartAddedEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .summaryIndex(0)
                                    .part(ResponseReasoningSummaryPartAddedEvent.Part.builder()
                                            .text("")
                                            .build())
                                    .build()));
        }

        @Override
        void onThinking(String delta) {
            if (delta.isEmpty()) {
                return;
            }
            thinking.append(delta);
            emit(
                    "response.reasoning_summary_text.delta",
                    seq -> ResponseStreamEvent.ofReasoningSummaryTextDelta(
                            ResponseReasoningSummaryTextDeltaEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .summaryIndex(0)
                                    .delta(delta)
                                    .build()));
        }

        @Override
        void onSignature(String delta) {
            signature.append(delta);
        }

        @Override
        void close() {
            var full = thinking.toString();
            emit(
                    "response.reasoning_summary_text.done",
                    seq -> ResponseStreamEvent.ofReasoningSummaryTextDone(
                            ResponseReasoningSummaryTextDoneEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .summaryIndex(0)
                                    .text(full)
                                    .build()));
            emit(
                    "response.reasoning_summary_part.done",
                    seq -> ResponseStreamEvent.ofReasoningSummaryPartDone(
                            ResponseReasoningSummaryPartDoneEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .summaryIndex(0)
                                    .part(ResponseReasoningSummaryPartDoneEvent.Part.builder()
                                            .text(full)
                                            .build())
                                    .build()));
            emitDone();
        }

        @Override
        ResponseOutputItem item() {
            var text = thinking.toString();
            var wrapper = done && !signature.isEmpty()
                    ? Optional.of(MessagesReasoningWrapper.signed(model, text, signature.toString()))
                    : Optional.<MessagesReasoningWrapper>empty();
            return ResponseOutputItem.ofReasoning(
                    ResponsesOutputItems.reasoning(id, text, wrapper, reasoningStatus(done)));
        }
    }

    private static ResponseReasoningItem.Status reasoningStatus(boolean done) {
        return done ? ResponseReasoningItem.Status.COMPLETED : ResponseReasoningItem.Status.IN_PROGRESS;
    }

    private final class RedactedItem extends Block {

        private final String data;

        RedactedItem(int outputIndex, String data) {
            super(outputIndex, ids.reasoning(outputIndex));
            this.data = data;
        }

        @Override
        void open() {
            emitAdded(ResponseOutputItem.ofReasoning(
                    ResponsesOutputItems.reasoning(id, "", Optional.empty(), reasoningStatus(false))));
            close();
        }

        @Override
        void close() {
            emitDone();
        }

        @Override
        ResponseOutputItem item() {
            return ResponseOutputItem.ofReasoning(ResponsesOutputItems.reasoning(
                    id, "", Optional.of(MessagesReasoningWrapper.redacted(model, data)), reasoningStatus(true)));
        }
    }

    private final class FunctionItem extends Block {

        private final String callId;
        private final ToolNames.ResponsesToolName name;
        private final Optional<String> initialArguments;
        private final StringBuilder arguments = new StringBuilder();

        FunctionItem(int outputIndex, ToolUseBlock use) {
            super(outputIndex, ids.functionCall(outputIndex));
            this.callId = use.id();
            this.name = names.toResponses(use.name());
            this.initialArguments = initialArguments(use._input());
        }

        @Override
        void open() {
            emitAdded(item());
        }

        @Override
        void onInputJson(String json) {
            if (json.isEmpty()) {
                return;
            }
            arguments.append(json);
            emit(
                    "response.function_call_arguments.delta",
                    seq -> ResponseStreamEvent.ofFunctionCallArgumentsDelta(
                            ResponseFunctionCallArgumentsDeltaEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .delta(json)
                                    .build()));
        }

        @Override
        void close() {
            done = true;
            var full = currentArguments();
            emit(
                    "response.function_call_arguments.done",
                    seq -> ResponseStreamEvent.ofFunctionCallArgumentsDone(
                            ResponseFunctionCallArgumentsDoneEvent.builder()
                                    .sequenceNumber(seq)
                                    .itemId(id)
                                    .outputIndex(outputIndex)
                                    .arguments(full)
                                    .build()));
            emitDone();
        }

        @Override
        ResponseOutputItem item() {
            var status = done ? ResponseFunctionToolCall.Status.COMPLETED : ResponseFunctionToolCall.Status.IN_PROGRESS;
            var call = ResponsesOutputItems.functionCall(id, callId, name.name(), currentArguments(), status);
            var namespace = name.namespace();
            return ResponseOutputItem.ofFunctionCall(
                    namespace == null
                            ? call
                            : call.toBuilder().namespace(namespace).build());
        }

        private String currentArguments() {
            if (!arguments.isEmpty()) {
                return arguments.toString();
            }
            return done ? initialArguments.orElse("{}") : "";
        }

        private static Optional<String> initialArguments(JsonValue input) {
            JsonField<?> field = input;
            return field.asObject().filter(object -> !object.isEmpty()).map(object -> MessagesJson.toString(input));
        }
    }

    private final class WebSearchItem extends Block {

        private final Optional<String> initialQuery;
        private final StringBuilder queryJson = new StringBuilder();
        private String query = "";
        private List<String> sources = List.of();
        private ResponseFunctionWebSearch.Status status = ResponseFunctionWebSearch.Status.IN_PROGRESS;
        private boolean isUseOver;

        WebSearchItem(int outputIndex, ServerToolUseBlock use) {
            super(outputIndex, ids.webSearch(outputIndex));
            this.initialQuery = queryOf(use._input());
        }

        @Override
        void open() {
            emitAdded(item());
            emit(
                    "response.web_search_call.in_progress",
                    seq -> ResponseStreamEvent.ofWebSearchCallInProgress(ResponseWebSearchCallInProgressEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .build()));
            emit(
                    "response.web_search_call.searching",
                    seq -> ResponseStreamEvent.ofWebSearchCallSearching(ResponseWebSearchCallSearchingEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .build()));
        }

        @Override
        void onInputJson(String json) {
            queryJson.append(json);
        }

        /** The end of the {@code server_tool_use} block: the query is known, the item waits for the result. */
        @Override
        void close() {
            query = MessagesJson.object(queryJson.toString())
                    .flatMap(WebSearchItem::queryOf)
                    .or(() -> initialQuery)
                    .orElse("");
            isUseOver = true;
        }

        @Override
        void shutdown() {
            if (done) {
                return;
            }
            if (!isUseOver) {
                close();
            }
            complete(List.of(), ResponseFunctionWebSearch.Status.COMPLETED);
        }

        void complete(List<String> sources, ResponseFunctionWebSearch.Status status) {
            this.sources = sources;
            this.status = status;
            emit(
                    "response.web_search_call.completed",
                    seq -> ResponseStreamEvent.ofWebSearchCallCompleted(ResponseWebSearchCallCompletedEvent.builder()
                            .sequenceNumber(seq)
                            .itemId(id)
                            .outputIndex(outputIndex)
                            .build()));
            emitDone();
        }

        @Override
        ResponseOutputItem item() {
            var shownStatus = done ? status : ResponseFunctionWebSearch.Status.IN_PROGRESS;
            return ResponseOutputItem.ofWebSearchCall(ResponsesOutputItems.webSearch(id, query, sources, shownStatus));
        }

        private static Optional<String> queryOf(JsonValue input) {
            return member(input, "query").flatMap(MessagesJson::string);
        }
    }
}
