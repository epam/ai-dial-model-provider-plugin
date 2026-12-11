package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonField;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.messages.MessageDeltaUsage;
import com.anthropic.models.messages.OutputTokensDetails;
import com.anthropic.models.messages.ServerToolUsage;
import com.anthropic.models.messages.Usage;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseFunctionWebSearch;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseUsage;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The token counters of the two APIs, each into the other. The Responses API's {@code input_tokens} includes what the
 * cache read and wrote; the Messages API's leaves it out. The arithmetic is written once, here.
 * {@link #toMessages} reads a Responses usage strictly, as the SDK's required fields are; {@link #toResponses}
 * reads a Messages usage leniently, as the Messages API leaves out every counter it has nothing to say about.
 */
final class UsageTranslator {

    private static final Logger log = LoggerFactory.getLogger(UsageTranslator.class);

    private UsageTranslator() {}

    /**
     * The tokens as Anthropic counts them: {@code input_tokens} excludes the cache reads and writes, so the
     * breakdown is capped for the counters to add up. With no usage at all, the tokens are 0 and the rest is not known.
     *
     * @throws OpenAIInvalidDataException when a counter it reads is missing or mistyped
     */
    static Usage toMessages(Response response) {
        ResponseUsage tokens = response.usage().orElse(null);
        if (tokens == null) {
            return usageBuilder()
                    .inputTokens(0)
                    .outputTokens(0)
                    .cacheReadInputTokens(Optional.empty())
                    .cacheCreationInputTokens(Optional.empty())
                    .outputTokensDetails(Optional.empty())
                    .serverToolUse(Optional.empty())
                    .build();
        }
        long input;
        long output;
        long cached;
        long written;
        long thinking;
        try {
            input = tokens.inputTokens();
            output = tokens.outputTokens();
            cached = tokens.inputTokensDetails().cachedTokens();
            written = tokens.inputTokensDetails().cacheWriteTokens();
            thinking = tokens.outputTokensDetails().reasoningTokens();
        } catch (OpenAIInvalidDataException e) {
            log.debug("Invalid usage: {}", tokens, e);
            throw new OpenAIInvalidDataException("The usage is invalid", e);
        }
        long cacheRead = Math.min(cached, input);
        long cacheWrite = Math.min(written, input - cacheRead);
        return usageBuilder()
                .inputTokens(input - cacheRead - cacheWrite)
                .outputTokens(output)
                .cacheReadInputTokens(cacheRead)
                .cacheCreationInputTokens(cacheWrite)
                .outputTokensDetails(
                        OutputTokensDetails.builder().thinkingTokens(thinking).build())
                .serverToolUse(webSearchCounts(response.output()))
                .build();
    }

    /** A usage with what the translator never says (the cache's TTLs, the service tier, ...) said to be null. */
    static Usage.Builder usageBuilder() {
        return Usage.builder()
                .cacheCreation(Optional.empty())
                .inferenceGeo(Optional.empty())
                .serviceTier(Optional.empty())
                .speed(Optional.empty());
    }

    static Optional<ServerToolUsage> webSearchCounts(List<ResponseOutputItem> output) {
        long searches = 0;
        long fetches = 0;
        for (var item : output) {
            if (!item.isWebSearchCall()) {
                continue;
            }
            ResponseFunctionWebSearch call = item.asWebSearchCall();
            ResponseFunctionWebSearch.Action action = call.action();
            if (action.search().isPresent()) {
                searches++;
            } else if (action.openPage().isPresent()) {
                fetches++;
            }
        }
        if (searches == 0 && fetches == 0) {
            return Optional.empty();
        }
        return Optional.of(ServerToolUsage.builder()
                .webSearchRequests(searches)
                .webFetchRequests(fetches)
                .build());
    }

    /** The usage of a whole message; none at all is zeros. */
    static ResponseUsage toResponses(JsonField<Usage> usage) {
        if (usage.isMissing() || usage.isNull()) {
            return counters(0, 0, 0, 0, 0);
        }
        return toResponses(usage.asKnown().orElseThrow(() -> new AnthropicInvalidDataException("usage is invalid")));
    }

    /** The usage of a whole message. */
    static ResponseUsage toResponses(Usage usage) {
        return toResponses(usage, Optional.empty());
    }

    /**
     * The usage of a streamed message: what {@code message_start} said, then what {@code message_delta} says, a counter
     * at a time (the output tokens of the delta are the total). A counter neither says is 0; one that is of the wrong
     * type is an error.
     *
     * @throws AnthropicInvalidDataException for a counter that is mistyped
     */
    static ResponseUsage toResponses(Usage start, Optional<MessageDeltaUsage> end) {
        long input = first(end.flatMap(e -> optional(e._inputTokens())), optional(start._inputTokens()));
        long cacheRead =
                first(end.flatMap(e -> optional(e._cacheReadInputTokens())), optional(start._cacheReadInputTokens()));
        long cacheWrite = first(
                end.flatMap(e -> optional(e._cacheCreationInputTokens())), optional(start._cacheCreationInputTokens()));
        long output = first(end.flatMap(e -> optional(e._outputTokens())), optional(start._outputTokens()));
        long thinking =
                first(end.flatMap(e -> thinking(e._outputTokensDetails())), thinking(start._outputTokensDetails()));
        return counters(input, cacheRead, cacheWrite, output, thinking);
    }

    private static Optional<Long> thinking(JsonField<OutputTokensDetails> details) {
        if (details.isMissing() || details.isNull()) {
            return Optional.empty();
        }
        return optional(details.asKnown()
                .orElseThrow(() -> new AnthropicInvalidDataException("output_tokens_details is invalid"))
                ._thinkingTokens());
    }

    private static Optional<Long> optional(JsonField<Long> counter) {
        if (counter.isMissing() || counter.isNull()) {
            return Optional.empty();
        }
        return Optional.of(counter.asKnown().orElseThrow(() -> new AnthropicInvalidDataException("usage is invalid")));
    }

    private static long first(Optional<Long> preferred, Optional<Long> other) {
        return preferred.or(() -> other).orElse(0L);
    }

    private static ResponseUsage counters(long input, long cacheRead, long cacheWrite, long output, long thinking) {
        long total = input + cacheRead + cacheWrite;
        return ResponseUsage.builder()
                .inputTokens(total)
                .inputTokensDetails(ResponseUsage.InputTokensDetails.builder()
                        .cachedTokens(cacheRead)
                        .cacheWriteTokens(cacheWrite)
                        .build())
                .outputTokens(output)
                .outputTokensDetails(ResponseUsage.OutputTokensDetails.builder()
                        .reasoningTokens(thinking)
                        .build())
                .totalTokens(total + output)
                .build();
    }
}
