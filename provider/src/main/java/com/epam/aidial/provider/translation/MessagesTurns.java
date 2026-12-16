package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaRedactedThinkingBlockParam;
import com.anthropic.models.beta.messages.BetaSystemMessageParam;
import com.anthropic.models.beta.messages.BetaThinkingBlockParam;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlockParam;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.epam.aidial.provider.translation.AnthropicModelCapabilities.SystemMessages;
import com.openai.models.responses.EasyInputMessage;
import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseInputContent;
import com.openai.models.responses.ResponseInputItem;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseReasoningItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code input} items of a Responses request as the {@code messages} of a Messages request. A turn is a run of
 * items of one role; an output comes before the user text that follows the call it answers; a reasoning item of this
 * translator's is the thinking block in front of the items that follow it. System and developer messages before the
 * conversation starts are the system prompt; a later one stays where it is, as hoisting it would change the prefix the
 * cache is keyed on: a {@code system} message when the model takes one at that place, a {@code <system-reminder>} in
 * the user turn when it does not. Every block remembers the item it came from, for the cache affinity headers.
 */
final class MessagesTurns {

    private static final Logger log = LoggerFactory.getLogger(MessagesTurns.class);

    private static final String NO_OUTPUT = "(no output)";

    /** The text of the system prompt, and the input item it came from ({@code -1}: the instructions). */
    record SystemText(String text, int item) {}

    /**
     * @param inputOfBlock for each message, for each block, the index of the input item it came from
     * @param thinkingUsable whether the last tool call of the conversation starts with a thinking block, as the
     *     Messages API requires of it when it thinks
     */
    record Result(
            List<BetaMessageParam> messages,
            List<SystemText> system,
            List<int[]> inputOfBlock,
            boolean thinkingUsable) {}

    private enum Role {
        USER,
        ASSISTANT,
        SYSTEM
    }

    private record MessagesBlock(BetaContentBlockParam content, int item, boolean isResult) {}

    private record MessagesTurn(Role role, List<MessagesBlock> blocks) {

        MessagesTurn(Role role) {
            this(role, new ArrayList<>());
        }
    }

    private record ResponsesTurn(Role role, List<BetaContentBlockParam> blocks) {}

    private final MessagesRequestBlocks blocks;
    private final ToolNames names;
    private final String model;
    private final SystemMessages systemMessages;
    private final Dropped dropped;
    private final List<MessagesTurn> turns = new ArrayList<>();
    private final List<SystemText> system = new ArrayList<>();
    private boolean started;

    MessagesTurns(
            MessagesRequestBlocks blocks,
            ToolNames names,
            String model,
            SystemMessages systemMessages,
            Dropped dropped) {
        this.blocks = blocks;
        this.names = names;
        this.model = model;
        this.systemMessages = systemMessages;
        this.dropped = dropped;
    }

    /**
     * @throws InvalidRequestException for an item the translator cannot take, or a call without its output or an output
     *     without its call
     */
    Result of(List<ResponseInputItem> items) {
        for (var i = 0; i < items.size(); i++) {
            item(items.get(i), i);
        }
        remindWhereSystemMessageCannotStand();
        for (var turn : turns) {
            if (turn.role() == Role.USER) {
                // The outputs answer the calls of the previous turn, so they come first
                turn.blocks().sort((a, b) -> Boolean.compare(b.isResult(), a.isResult()));
            }
        }
        checkCallsAndOutputs();
        var messages = new ArrayList<BetaMessageParam>();
        var inputOfBlock = new ArrayList<int[]>();
        for (var turn : turns) {
            messages.add(messageParam(turn));
            inputOfBlock.add(
                    turn.blocks().stream().mapToInt(MessagesBlock::item).toArray());
        }
        return new Result(messages, List.copyOf(system), inputOfBlock, thinkingUsable());
    }

    private static BetaMessageParam messageParam(MessagesTurn turn) {
        var content = turn.blocks().stream().map(MessagesBlock::content).toList();
        return switch (turn.role()) {
            case USER -> BetaMessageParam.ofUserOfContentBlockParams(content);
            case ASSISTANT -> BetaMessageParam.ofAssistantOfContentBlockParams(content);
            case SYSTEM ->
                BetaMessageParam.ofSystemOfBlocks(content.stream()
                        .map(block -> BetaSystemMessageParam.Content.SystemMessageContentBlock.ofText(block.asText()))
                        .toList());
        };
    }

    private void item(ResponseInputItem item, int index) {
        Optional<ResponsesTurn> message = responsesTurn(item, index);
        if (message.isPresent()) {
            message(message.get(), index);
        } else if (item.reasoning().isPresent()) {
            reasoning(item.asReasoning(), index);
        } else if (item.functionCall().isPresent()) {
            append(Role.ASSISTANT, functionCall(item.asFunctionCall()), index, false);
        } else if (item.functionCallOutput().isPresent()) {
            append(Role.USER, functionCallOutput(item.asFunctionCallOutput()), index, true);
        } else if (item.itemReference().isPresent()) {
            throw new InvalidRequestException(
                    "input[" + index + "]: item_reference is not supported: the translator keeps no state");
        } else {
            ResponsesJson.typelessMessage(item)
                    .map(easy -> easyTurn(easy, index))
                    .ifPresentOrElse(
                            turn -> message(turn, index),
                            () -> dropped.add("input item "
                                    + ResponsesJson.getType(item._json().orElse(null))));
        }
    }

    private Optional<ResponsesTurn> responsesTurn(ResponseInputItem item, int index) {
        if (item.easyInputMessage().isPresent()) {
            EasyInputMessage easy = item.asEasyInputMessage();
            return Optional.of(easyTurn(easy, index));
        }
        if (item.message().isPresent()) {
            ResponseInputItem.Message message = item.asMessage();
            return Optional.of(new ResponsesTurn(role(message.role(), index), partBlocks(message.content())));
        }
        if (item.responseOutputMessage().isPresent()) {
            ResponseOutputMessage output = item.asResponseOutputMessage();
            var texts = new ArrayList<BetaContentBlockParam>();
            for (var part : output.content()) {
                String text = part.isOutputText()
                        ? part.asOutputText().text()
                        : part.asRefusal().refusal();
                texts.addAll(MessagesRequestBlocks.texts(text));
            }
            return Optional.of(new ResponsesTurn(Role.ASSISTANT, texts));
        }
        return Optional.empty();
    }

    private ResponsesTurn easyTurn(EasyInputMessage easy, int index) {
        var content = easy.content();
        List<BetaContentBlockParam> parts = content.isTextInput()
                ? MessagesRequestBlocks.texts(content.asTextInput())
                : partBlocks(content.asResponseInputMessageContentList());
        return new ResponsesTurn(role(easy.role(), index), parts);
    }

    private static Role role(EasyInputMessage.Role role, int index) {
        return switch (role.value()) {
            case USER -> Role.USER;
            case ASSISTANT -> Role.ASSISTANT;
            case SYSTEM, DEVELOPER -> Role.SYSTEM;
            case _UNKNOWN -> throw unsupportedRole(role.asString(), index);
        };
    }

    private static Role role(ResponseInputItem.Message.Role role, int index) {
        return switch (role.value()) {
            case USER -> Role.USER;
            case SYSTEM, DEVELOPER -> Role.SYSTEM;
            case _UNKNOWN -> throw unsupportedRole(role.asString(), index);
        };
    }

    private static InvalidRequestException unsupportedRole(String role, int index) {
        return new InvalidRequestException("input[" + index + "]: unsupported role " + role);
    }

    private List<BetaContentBlockParam> partBlocks(List<ResponseInputContent> parts) {
        var result = new ArrayList<BetaContentBlockParam>();
        parts.forEach(part -> result.addAll(blocks.of(part)));
        return result;
    }

    private void message(ResponsesTurn turn, int index) {
        switch (turn.role()) {
            // The null branch is required to enable exhaustiveness check of
            // the pattern matching over the enum.
            case null -> throw new IllegalStateException("A turn has no role");
            case USER, ASSISTANT -> turn.blocks().forEach(block -> append(turn.role(), block, index, false));
            case SYSTEM -> systemMessage(turn.blocks(), index);
        }
    }

    private void systemMessage(List<BetaContentBlockParam> blocks, int index) {
        String text = blocks.stream()
                .filter(BetaContentBlockParam::isText)
                .map(block -> block.asText().text())
                .collect(Collectors.joining("\n\n"));
        if (text.isBlank()) {
            return;
        }
        if (!started) {
            system.add(new SystemText(text, index));
        } else if (systemMessages == SystemMessages.NONE) {
            append(Role.USER, reminder(text), index, false);
        } else {
            append(Role.SYSTEM, MessagesRequestBlocks.text(text), index, false);
        }
    }

    private static BetaContentBlockParam reminder(String text) {
        return MessagesRequestBlocks.text("<system-reminder>\n" + text + "\n</system-reminder>");
    }

    /** The reminder is the fallback for a {@code system} message at a place the model does not take it. */
    private void remindWhereSystemMessageCannotStand() {
        var placed = new ArrayList<MessagesTurn>();
        for (var i = 0; i < turns.size(); i++) {
            var turn = turns.get(i);
            if (turn.role() == Role.SYSTEM && !systemMessageCanStandAt(i)) {
                turn = reminders(turn);
            }
            var last = placed.isEmpty() ? null : placed.getLast();
            if (last != null && last.role() == Role.USER && turn.role() == Role.USER) {
                last.blocks().addAll(turn.blocks());
            } else {
                placed.add(turn);
            }
        }
        turns.clear();
        turns.addAll(placed);
    }

    private boolean systemMessageCanStandAt(int index) {
        if (index == 0 || turns.get(index - 1).role() != Role.USER) {
            return false;
        }
        if (index < turns.size() - 1 && turns.get(index + 1).role() != Role.ASSISTANT) {
            return false;
        }
        return systemMessages == SystemMessages.AFTER_USER
                || turns.get(index - 1).blocks().stream().noneMatch(MessagesBlock::isResult);
    }

    private static MessagesTurn reminders(MessagesTurn system) {
        var user = new MessagesTurn(Role.USER);
        for (var block : system.blocks()) {
            var text = block.content().asText().text();
            user.blocks().add(new MessagesBlock(reminder(text), block.item(), false));
        }
        return user;
    }

    private void reasoning(ResponseReasoningItem item, int index) {
        Optional<MessagesReasoningWrapper> wrapper =
                item.encryptedContent().flatMap(encrypted -> MessagesReasoningWrapper.decode(encrypted, model));
        if (wrapper.isEmpty()) {
            log.debug("Dropping a reasoning item: it isn't a thinking block of {}", model);
            return;
        }
        MessagesReasoningWrapper thinking = wrapper.get();
        BetaContentBlockParam block = thinking.redacted() != null
                ? BetaContentBlockParam.ofRedactedThinking(BetaRedactedThinkingBlockParam.builder()
                        .data(thinking.redacted())
                        .build())
                : BetaContentBlockParam.ofThinking(BetaThinkingBlockParam.builder()
                        .thinking(thinking.thinking())
                        .signature(thinking.signature())
                        .build());
        append(Role.ASSISTANT, block, index, false);
    }

    @SuppressWarnings("unchecked")
    private BetaContentBlockParam functionCall(ResponseFunctionToolCall call) {
        return BetaContentBlockParam.ofToolUse(BetaToolUseBlockParam.builder()
                .id(ToolCallIdNormalizer.normalize(call.callId()))
                .name(names.toMessages(call.namespace().orElse(null), call.name()))
                .input(arguments(call.arguments()))
                .build());
    }

    private static JsonValue arguments(String arguments) {
        if (arguments.isBlank()) {
            return JsonValue.from(java.util.Map.of());
        }
        return MessagesJson.object(arguments)
                .orElseThrow(() -> new InvalidRequestException("function_call: arguments are not a JSON object"));
    }

    private BetaContentBlockParam functionCallOutput(ResponseInputItem.FunctionCallOutput output) {
        String callId = output.callId()
                .orElseThrow(() -> new InvalidRequestException("function_call_output: call_id is required"));
        var result = BetaToolResultBlockParam.builder().toolUseId(ToolCallIdNormalizer.normalize(callId));
        var content = output.output();
        if (content.isString()) {
            result.content(content.asString().isBlank() ? NO_OUTPUT : content.asString());
        } else {
            BetaToolResultBlockParam.Content parts = blocks.toolOutput(content.asResponseFunctionCallOutputItemList());
            if (parts.blocks().filter(list -> !list.isEmpty()).isPresent()) {
                result.content(parts);
            } else {
                result.content(NO_OUTPUT);
            }
        }
        return BetaContentBlockParam.ofToolResult(result.build());
    }

    private void append(Role role, BetaContentBlockParam block, int item, boolean isResult) {
        started = true;
        MessagesTurn last = turns.isEmpty() ? null : turns.getLast();
        if (last == null || last.role() != role) {
            last = new MessagesTurn(role);
            turns.add(last);
        }
        last.blocks().add(new MessagesBlock(block, item, isResult));
    }

    private void checkCallsAndOutputs() {
        Set<String> pending = new HashSet<>();
        for (var turn : turns) {
            if (turn.role() == Role.ASSISTANT) {
                requireAnswered(pending);
                turn.blocks().stream()
                        .map(MessagesBlock::content)
                        .filter(BetaContentBlockParam::isToolUse)
                        .forEach(block -> pending.add(block.asToolUse().id()));
            } else {
                for (var block : turn.blocks()) {
                    if (block.isResult()) {
                        String id = block.content().asToolResult().toolUseId();
                        if (!pending.remove(id)) {
                            throw new InvalidRequestException(
                                    "No tool call found for function call output with call_id " + id);
                        }
                    }
                }
                requireAnswered(pending);
            }
        }
        requireAnswered(pending);
    }

    private static void requireAnswered(Set<String> pending) {
        if (!pending.isEmpty()) {
            throw new InvalidRequestException("No tool output found for function call "
                    + pending.iterator().next());
        }
    }

    /** The last assistant turn with a tool call, if no user message follows it: the one a thinking model checks. */
    private boolean thinkingUsable() {
        for (var t = turns.size() - 1; t >= 0; t--) {
            MessagesTurn turn = turns.get(t);
            if (turn.role() == Role.USER && turn.blocks().stream().anyMatch(block -> !block.isResult())) {
                return true;
            }
            if (turn.role() == Role.ASSISTANT
                    && turn.blocks().stream().anyMatch(block -> block.content().isToolUse())) {
                BetaContentBlockParam first = turn.blocks().getFirst().content();
                return first.isThinking() || first.isRedactedThinking();
            }
        }
        return true;
    }
}
