package com.epam.aidial.provider.translation;

import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive;
import com.anthropic.models.beta.messages.BetaThinkingConfigDisabled;
import com.anthropic.models.beta.messages.BetaThinkingConfigEnabled;
import com.anthropic.models.beta.messages.BetaThinkingConfigParam;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.openai.models.Reasoning;
import com.openai.models.ReasoningEffort;
import java.util.Optional;

/**
 * What {@code reasoning} of a Responses request asks of the Messages API: whether and how the model thinks, and with
 * what effort. How a model is asked depends on the model ({@link AnthropicModelCapabilities}). The mirror of {@link
 * ResponsesReasoning}: no summary asked is the display {@code omitted}.
 */
record MessagesReasoning(Optional<BetaThinkingConfigParam> thinking, Optional<BetaOutputConfig.Effort> effort) {

    private static final long MIN_BUDGET = 1024;

    static final MessagesReasoning NONE = new MessagesReasoning(Optional.empty(), Optional.empty());

    /**
     * @throws InvalidRequestException for an effort the Messages API has no word for
     */
    @SuppressWarnings("deprecation")
    static MessagesReasoning toMessages(
            Optional<Reasoning> reasoning, AnthropicModelCapabilities model, long maxTokens, Dropped dropped) {
        if (reasoning.isEmpty()) {
            return NONE;
        }
        Optional<ReasoningEffort> effort = reasoning.get().effort();
        boolean summary = reasoning.get().summary().isPresent()
                || reasoning.get().generateSummary().isPresent();
        if (effort.isEmpty() && !summary) {
            return NONE;
        }
        if (effort.filter(e -> e.value() == ReasoningEffort.Value.NONE).isPresent()) {
            return disabled(model, dropped);
        }
        Optional<BetaOutputConfig.Effort> mapped = effort.map(MessagesReasoning::messagesEffort);
        return switch (model.thinking()) {
            case ADAPTIVE_ONLY, ADAPTIVE -> adaptive(mapped, summary);
            case BUDGET -> budget(mapped, summary, maxTokens, dropped);
        };
    }

    private static MessagesReasoning disabled(AnthropicModelCapabilities model, Dropped dropped) {
        if (!model.canDisableThinking()) {
            dropped.add("reasoning.effort none: the model always thinks");
            return NONE;
        }
        return new MessagesReasoning(
                Optional.of(BetaThinkingConfigParam.ofDisabled(
                        BetaThinkingConfigDisabled.builder().build())),
                Optional.empty());
    }

    private static MessagesReasoning adaptive(Optional<BetaOutputConfig.Effort> effort, boolean summary) {
        var config = BetaThinkingConfigAdaptive.builder()
                .display(
                        summary
                                ? BetaThinkingConfigAdaptive.Display.SUMMARIZED
                                : BetaThinkingConfigAdaptive.Display.OMITTED)
                .build();
        return new MessagesReasoning(Optional.of(BetaThinkingConfigParam.ofAdaptive(config)), effort);
    }

    private static MessagesReasoning budget(
            Optional<BetaOutputConfig.Effort> effort, boolean summary, long maxTokens, Dropped dropped) {
        if (maxTokens <= MIN_BUDGET) {
            dropped.add("reasoning: max_output_tokens leaves no room for a thinking budget");
            return NONE;
        }
        long budget = Math.min(budgetOf(effort.orElse(BetaOutputConfig.Effort.MEDIUM)), maxTokens - 1);
        var config = BetaThinkingConfigEnabled.builder()
                .budgetTokens(budget)
                .display(
                        summary
                                ? BetaThinkingConfigEnabled.Display.SUMMARIZED
                                : BetaThinkingConfigEnabled.Display.OMITTED)
                .build();
        return new MessagesReasoning(Optional.of(BetaThinkingConfigParam.ofEnabled(config)), Optional.empty());
    }

    private static long budgetOf(BetaOutputConfig.Effort effort) {
        return switch (effort.value()) {
            case LOW -> 2048;
            case MEDIUM, _UNKNOWN -> 8192;
            case HIGH -> 16_384;
            case XHIGH -> 32_768;
            case MAX -> 49_152;
        };
    }

    /** {@code minimal} has no Messages word: it is the lowest one. */
    private static BetaOutputConfig.Effort messagesEffort(ReasoningEffort effort) {
        return switch (effort.value()) {
            case MINIMAL, LOW -> BetaOutputConfig.Effort.LOW;
            case MEDIUM -> BetaOutputConfig.Effort.MEDIUM;
            case HIGH -> BetaOutputConfig.Effort.HIGH;
            case XHIGH -> BetaOutputConfig.Effort.XHIGH;
            case MAX -> BetaOutputConfig.Effort.MAX;
            case NONE, _UNKNOWN ->
                throw new InvalidRequestException("Cannot convert OpenAI Responses API reasoning effort "
                        + effort.asString() + " to an Anthropic Messages API effort");
        };
    }

    boolean isThinking() {
        return thinking.filter(t -> !t.isDisabled()).isPresent();
    }

    MessagesReasoning withoutThinking() {
        return new MessagesReasoning(Optional.empty(), effort);
    }
}
