package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMetadata;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaToolChoice;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.epam.aidial.provider.api.CacheHeaders.ResponsesCacheHeaders;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.responses.EasyInputMessage;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.ResponseFormatTextConfig;
import com.openai.models.responses.ResponseIncludable;
import com.openai.models.responses.ResponseInputItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Responses API request as a Messages API request. Pure: no I/O, and the same request always gives the same body.
 * What it reads of the request it reads through the SDK's typed getters, which throw on a field of the wrong type.
 */
final class MessagesRequest {

    private static final Logger log = LoggerFactory.getLogger(MessagesRequest.class);

    private static final int MAX_USER_LENGTH = 256;

    private MessagesRequest() {}

    /**
     * @param request the Messages request, without {@code stream}
     * @param echo what the answer says back of the request
     * @param names the tool names of the request, to restore in the answer
     */
    record Translation(
            MessageCreateParams.Builder request,
            ResponsesCacheHeaders cacheHeaders,
            ResponsesEcho echo,
            ToolNames names) {}

    /**
     * @param model the model the Messages request names, and the one whose capabilities decide how it is asked to think
     * @param deployment the deployment that serves the request, whose thinking blocks the client sends back
     * @param defaultMaxTokens the {@code max_tokens} of a request that sets no {@code max_output_tokens}
     * @param cacheAsked whether DIAL Core asks for the cache breakpoint
     * @throws InvalidRequestException when the request cannot be translated
     * @throws com.openai.errors.OpenAIInvalidDataException when a field it reads is mistyped
     */
    static Translation translate(
            ResponseCreateParams.Body request,
            String model,
            @Nullable String deployment,
            OptionalInt defaultMaxTokens,
            boolean cacheAsked) {
        rejectStateful(request);
        var dropped = Dropped.fromResponsesRequest();
        var names = new ToolNames();
        var capabilities = AnthropicModelCapabilities.of(model);
        long maxTokens = maxTokens(request, defaultMaxTokens, capabilities);
        var body = MessageCreateParams.builder().model(model).maxTokens(maxTokens);

        var turns = new MessagesTurns(
                new MessagesRequestBlocks(dropped),
                names,
                deployment == null ? "" : deployment,
                capabilities.systemMessages(),
                dropped);
        MessagesTurns.Result input = turns.of(items(request));
        if (input.messages().isEmpty()) {
            throw new InvalidRequestException("input: at least one message is required");
        }
        body.messages(input.messages());
        List<Integer> inputOfSystem = system(body, request, input);

        var tools = new MessagesTools(names, dropped).toMessages(request);
        if (!tools.tools().isEmpty()) {
            body.tools(tools.tools().stream().map(MessagesTools.Entry::tool).toList());
        }
        tools.choice().ifPresent(body::toolChoice);

        MessagesReasoning thinking =
                MessagesReasoning.toMessages(request.reasoning(), capabilities, maxTokens, dropped);
        thinking = preflight(thinking, input, tools.choice(), dropped);
        thinking.thinking().ifPresent(body::thinking);
        outputConfig(request, thinking, dropped).ifPresent(body::outputConfig);
        sampling(request, body, capabilities, thinking, dropped);

        userId(request, dropped)
                .ifPresent(id -> body.metadata(BetaMetadata.builder().userId(id).build()));
        request.serviceTier().ifPresent(tier -> ServiceTiers.toMessages(tier)
                .ifPresentOrElse(body::serviceTier, () -> dropped.add("service_tier " + tier.asString())));
        body.cacheControl(BetaCacheControlEphemeral.builder().build());
        droppedMembers(request, dropped);
        dropped.warn(log);

        var cache = new ResponsesCacheHeaders(
                tools.tools().stream().map(MessagesTools.Entry::source).toList(),
                inputOfSystem,
                input.inputOfBlock(),
                cacheAsked);
        return new Translation(body, cache, ResponsesEcho.of(request), names);
    }

    private static List<ResponseInputItem> items(ResponseCreateParams.Body request) {
        try {
            ResponseCreateParams.Input input =
                    request.input().orElseThrow(() -> new InvalidRequestException("input: Field required"));
            if (input.isResponse()) {
                return input.asResponse();
            }
            return List.of(ResponseInputItem.ofEasyInputMessage(EasyInputMessage.builder()
                    .role(EasyInputMessage.Role.USER)
                    .content(input.asText())
                    .type(EasyInputMessage.Type.MESSAGE)
                    .build()));
        } catch (OpenAIInvalidDataException e) {
            throw new InvalidRequestException("input: must be a string or a list of items");
        }
    }

    private static long maxTokens(
            ResponseCreateParams.Body request, OptionalInt defaultMaxTokens, AnthropicModelCapabilities capabilities) {
        long wanted = request.maxOutputTokens()
                .or(() -> defaultMaxTokens.isPresent()
                        ? Optional.of((long) defaultMaxTokens.getAsInt())
                        : Optional.empty())
                .orElseThrow(() -> new InvalidRequestException(
                        "max_output_tokens: required: the Messages API needs a limit and none is configured"));
        if (wanted < 1) {
            throw new InvalidRequestException("max_output_tokens: must be positive");
        }
        return capabilities.maxOutputTokens().isPresent()
                ? Math.min(wanted, capabilities.maxOutputTokens().getAsInt())
                : wanted;
    }

    /** The instructions, then the system messages before the conversation; the input item each came from. */
    private static List<Integer> system(
            MessageCreateParams.Builder body, ResponseCreateParams.Body request, MessagesTurns.Result input) {
        var texts = new ArrayList<String>();
        var sources = new ArrayList<Integer>();
        request.instructions().filter(text -> !text.isBlank()).ifPresent(text -> {
            texts.add(text);
            sources.add(-1);
        });
        for (var system : input.system()) {
            texts.add(system.text());
            sources.add(system.item());
        }
        if (texts.size() == 1) {
            body.system(texts.getFirst());
        } else if (!texts.isEmpty()) {
            body.systemOfBetaTextBlockParams(texts.stream()
                    .map(text -> BetaTextBlockParam.builder().text(text).build())
                    .toList());
        }
        return sources;
    }

    /**
     * What the Messages API would refuse: thinking, when the last tool call does not start with a thinking block (the
     * client did not send ours back, or the conversation came from another model), or when a tool is forced.
     */
    private static MessagesReasoning preflight(
            MessagesReasoning thinking, MessagesTurns.Result input, Optional<BetaToolChoice> choice, Dropped dropped) {
        if (!thinking.isThinking()) {
            return thinking;
        }
        if (!input.thinkingUsable()) {
            dropped.add("reasoning: the last tool call of the input has no thinking block of this model to continue");
            return thinking.withoutThinking();
        }
        if (choice.filter(c -> c.isAny() || c.isTool()).isPresent()) {
            dropped.add("reasoning: the Messages API does not think when a tool is forced");
            return thinking.withoutThinking();
        }
        return thinking;
    }

    private static Optional<BetaOutputConfig> outputConfig(
            ResponseCreateParams.Body request, MessagesReasoning thinking, Dropped dropped) {
        var config = BetaOutputConfig.builder();
        boolean any = false;
        if (thinking.effort().isPresent()) {
            config.effort(thinking.effort().get());
            any = true;
        }
        Optional<ResponseFormatTextConfig> format = request.text().flatMap(text -> text.format());
        if (format.isPresent() && format.get().isJsonSchema()) {
            var schema = format.get().asJsonSchema().schema();
            config.format(BetaJsonOutputFormat.builder()
                    .schema(MessagesJson.convert(schema, BetaJsonOutputFormat.Schema.class))
                    .build());
            any = true;
        } else if (format.isPresent() && format.get().isJsonObject()) {
            dropped.add("text.format json_object: the Messages API has no JSON mode");
        }
        return any ? Optional.of(config.build()) : Optional.empty();
    }

    private static void sampling(
            ResponseCreateParams.Body request,
            MessageCreateParams.Builder body,
            AnthropicModelCapabilities capabilities,
            MessagesReasoning thinking,
            Dropped dropped) {
        request.temperature().ifPresent(temperature -> {
            if (!capabilities.takesSampling()) {
                dropped.add("temperature: the model takes no sampling parameters");
            } else if (thinking.isThinking() && temperature != 1.0) {
                dropped.add("temperature: the Messages API takes only 1 while the model thinks");
            } else {
                body.putAdditionalBodyProperty("temperature", JsonValue.from(temperature));
            }
        });
        request.topP().ifPresent(topP -> {
            if (!capabilities.takesSampling()) {
                dropped.add("top_p: the model takes no sampling parameters");
            } else if (thinking.isThinking() && topP < 0.95) {
                dropped.add("top_p: the Messages API takes only 0.95 to 1 while the model thinks");
            } else {
                body.putAdditionalBodyProperty("top_p", JsonValue.from(topP));
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static Optional<?> truncationOf(ResponseCreateParams.Body request) {
        return request.truncation();
    }

    @SuppressWarnings("deprecation")
    private static Optional<String> userId(ResponseCreateParams.Body request, Dropped dropped) {
        Optional<String> user = request.safetyIdentifier().or(request::user).filter(id -> !id.isEmpty());
        if (user.isPresent() && user.get().length() > MAX_USER_LENGTH) {
            // Truncated, the id would name another user
            dropped.add("user: longer than the " + MAX_USER_LENGTH + " characters the Messages API accepts");
            return Optional.empty();
        }
        return user;
    }

    private static void rejectStateful(ResponseCreateParams.Body request) {
        if (request.previousResponseId().isPresent()) {
            throw new InvalidRequestException("previous_response_id is not supported: the translator keeps no state");
        }
        if (request.conversation().isPresent()) {
            throw new InvalidRequestException("conversation is not supported: the translator keeps no state");
        }
        if (request.prompt().isPresent()) {
            throw new InvalidRequestException("prompt is not supported: stored prompts are not available");
        }
        if (request.background().orElse(false)) {
            throw new InvalidRequestException("background responses are not supported");
        }
    }

    private static void droppedMembers(ResponseCreateParams.Body request, Dropped dropped) {
        if (request.metadata().isPresent()) {
            dropped.add("parameter metadata");
        }
        if (request.topLogprobs().isPresent()) {
            dropped.add("parameter top_logprobs");
        }
        if (truncationOf(request).isPresent()) {
            dropped.add("parameter truncation");
        }
        if (request.contextManagement().isPresent()) {
            dropped.add("parameter context_management");
        }
        if (request.text().flatMap(text -> text.verbosity()).isPresent()) {
            dropped.add("parameter text.verbosity");
        }
        request.include().ifPresent(include -> include.stream()
                .filter(item -> item.value() != ResponseIncludable.Value.REASONING_ENCRYPTED_CONTENT)
                .forEach(item -> dropped.add("include " + item.asString())));
    }
}
