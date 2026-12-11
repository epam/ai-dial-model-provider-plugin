package com.epam.aidial.provider.translation;

import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RedactedThinkingBlock;
import com.anthropic.models.messages.ServerToolUseBlock;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.ThinkingBlock;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.WebSearchResultBlock;
import com.anthropic.models.messages.WebSearchToolResultBlock;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseFunctionWebSearch;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputText;
import com.openai.models.responses.ResponseReasoningItem;
import com.openai.models.responses.ResponseStatus;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Messages API answer as a Responses API response, built with the OpenAI SDK's models. Each text block is a message
 * item of its own, a thinking block a reasoning item that carries it to the next turn, a tool use a function call, a
 * web search a web search call. Pure.
 *
 * <p>Blocks of a type the translator does not handle are dropped, with a warning.
 */
final class ResponsesAnswer {

    private static final Logger log = LoggerFactory.getLogger(ResponsesAnswer.class);

    private ResponsesAnswer() {}

    /**
     * @param model the model of the answer: the deployment's name
     * @throws com.anthropic.errors.AnthropicInvalidDataException when a field it reads is missing or mistyped
     */
    static Response response(Message message, String model, ResponsesEcho echo, ToolNames names, Clock clock) {
        var items = new Items(message.id(), model, names, searches(message));
        message.content().forEach(items::add);
        var incomplete = StopReasons.toResponses(message.stopReason());
        var response = echo.response(message.id(), model, clock.instant().getEpochSecond())
                .status(incomplete.isPresent() ? ResponseStatus.INCOMPLETE : ResponseStatus.COMPLETED)
                .output(items.output)
                .usage(UsageTranslator.toResponses(message._usage()));
        incomplete.ifPresent(reason -> response.incompleteDetails(
                Response.IncompleteDetails.builder().reason(reason).build()));
        return response.build();
    }

    /** The urls each web search found, by the id of the search. */
    private static Map<String, List<String>> searches(Message message) {
        var found = new HashMap<String, List<String>>();
        for (ContentBlock block : message.content()) {
            if (block.isWebSearchToolResult()) {
                WebSearchToolResultBlock result = block.asWebSearchToolResult();
                found.put(
                        result.toolUseId(),
                        result.content().resultBlocks().stream()
                                .flatMap(List::stream)
                                .map(WebSearchResultBlock::url)
                                .toList());
            }
        }
        return found;
    }

    private static final class Items {

        final List<ResponseOutputItem> output = new ArrayList<>();
        private final ResponsesItemIds ids;
        private final String model;
        private final ToolNames names;
        private final Map<String, List<String>> searches;

        Items(String messageId, String model, ToolNames names, Map<String, List<String>> searches) {
            this.ids = new ResponsesItemIds(messageId);
            this.model = model;
            this.names = names;
            this.searches = searches;
        }

        private Void visitText(TextBlock block) {
            ResponseOutputText text = ResponsesOutputItems.text(block.text(), annotations(block));
            output.add(ResponseOutputItem.ofMessage(ResponsesOutputItems.message(
                    ids.message(output.size()), List.of(text), ResponseOutputMessage.Status.COMPLETED)));
            return null;
        }

        private static List<ResponseOutputText.Annotation> annotations(TextBlock block) {
            var annotations = new ArrayList<ResponseOutputText.Annotation>();
            block.citations().stream().flatMap(List::stream).forEach(citation -> citation.webSearchResultLocation()
                    .ifPresent(location -> annotations.add(ResponsesOutputItems.urlCitation(
                            location.url(),
                            location.title().orElse(""),
                            0,
                            block.text().length()))));
            return annotations;
        }

        private Void visitThinking(ThinkingBlock block) {
            var wrapper = MessagesReasoningWrapper.signed(model, block.thinking(), block.signature());
            output.add(ResponseOutputItem.ofReasoning(ResponsesOutputItems.reasoning(
                    ids.reasoning(output.size()),
                    block.thinking(),
                    Optional.of(wrapper),
                    ResponseReasoningItem.Status.COMPLETED)));
            return null;
        }

        private Void visitRedactedThinking(RedactedThinkingBlock block) {
            output.add(ResponseOutputItem.ofReasoning(ResponsesOutputItems.reasoning(
                    ids.reasoning(output.size()),
                    "",
                    Optional.of(MessagesReasoningWrapper.redacted(model, block.data())),
                    ResponseReasoningItem.Status.COMPLETED)));
            return null;
        }

        private Void visitToolUse(ToolUseBlock block) {
            ToolNames.ResponsesToolName call = names.toResponses(block.name());
            output.add(ResponseOutputItem.ofFunctionCall(ResponsesOutputItems.functionCall(
                    ids.functionCall(output.size()),
                    block.id(),
                    call.name(),
                    call.namespace(),
                    MessagesJson.toString(block._input()),
                    ResponseFunctionToolCall.Status.COMPLETED)));
            return null;
        }

        private Void visitServerToolUse(ServerToolUseBlock block) {
            if (block.name() != ServerToolUseBlock.Name.WEB_SEARCH) {
                log.warn("Dropping an unsupported Messages API server tool use: {}", block.name());
                return null;
            }
            String query = MessagesJson.getWebSearchQuery(block._input());
            output.add(ResponseOutputItem.ofWebSearchCall(ResponsesOutputItems.webSearch(
                    ids.webSearch(output.size()),
                    query,
                    searches.getOrDefault(block.id(), List.of()),
                    ResponseFunctionWebSearch.Status.COMPLETED)));
            return null;
        }

        void add(ContentBlock block) {
            switch (block.type().value()) {
                case TEXT -> visitText(block.asText());
                case THINKING -> visitThinking(block.asThinking());
                case REDACTED_THINKING -> visitRedactedThinking(block.asRedactedThinking());
                case TOOL_USE -> visitToolUse(block.asToolUse());
                case SERVER_TOOL_USE -> visitServerToolUse(block.asServerToolUse());
                // its sources are read by searches(Message), and it is no item of its own
                case WEB_SEARCH_TOOL_RESULT -> {}
                default ->
                    log.warn(
                            "Dropping an unsupported Messages API content block: {}",
                            block._json().map(MessagesJson::getType).orElse("(none)"));
            }
        }
    }
}
