package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.anthropic.models.messages.MessageDeltaUsage;
import com.anthropic.models.messages.OutputTokensDetails;
import com.anthropic.models.messages.Usage;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseUsage;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class UsageTranslatorTest {

    private record Counts(long input, long cacheRead, long cacheWrite, long output, long thinking) {}

    static Stream<Counts> counts() {
        return Stream.of(
                new Counts(10, 0, 0, 2, 0),
                new Counts(0, 0, 0, 0, 0),
                new Counts(7, 3, 2, 5, 1),
                new Counts(100, 50_000, 0, 9, 0),
                new Counts(1, 0, 4096, 1, 1));
    }

    private static Usage messages(Counts c) {
        return UsageTranslator.usageBuilder()
                .inputTokens(c.input())
                .outputTokens(c.output())
                .cacheReadInputTokens(c.cacheRead())
                .cacheCreationInputTokens(c.cacheWrite())
                .outputTokensDetails(OutputTokensDetails.builder()
                        .thinkingTokens(c.thinking())
                        .build())
                .serverToolUse(Optional.empty())
                .build();
    }

    private static Response responseOf(ResponseUsage usage) {
        return Response.builder()
                .id("r")
                .createdAt(0.0)
                .model("m")
                .error(Optional.empty())
                .incompleteDetails(Optional.empty())
                .instructions(Optional.empty())
                .metadata(Optional.empty())
                .parallelToolCalls(true)
                .temperature(Optional.empty())
                .topP(Optional.empty())
                .toolChoice(com.openai.models.responses.ToolChoiceOptions.AUTO)
                .tools(java.util.List.of())
                .output(java.util.List.of())
                .usage(usage)
                .build();
    }

    @ParameterizedTest
    @MethodSource("counts")
    void theTwoDirectionsAreInverseWhenNoCapBites(Counts counts) {
        ResponseUsage responses = UsageTranslator.toResponses(messages(counts));
        assertEquals(counts.input() + counts.cacheRead() + counts.cacheWrite(), responses.inputTokens());
        assertEquals(counts.cacheRead(), responses.inputTokensDetails().cachedTokens());
        assertEquals(counts.cacheWrite(), responses.inputTokensDetails().cacheWriteTokens());
        assertEquals(counts.output(), responses.outputTokens());
        assertEquals(counts.thinking(), responses.outputTokensDetails().reasoningTokens());
        assertEquals(responses.inputTokens() + responses.outputTokens(), responses.totalTokens());

        Usage back = UsageTranslator.toMessages(responseOf(responses));
        assertEquals(counts.input(), back.inputTokens());
        assertEquals(Optional.of(counts.cacheRead()), back.cacheReadInputTokens());
        assertEquals(Optional.of(counts.cacheWrite()), back.cacheCreationInputTokens());
        assertEquals(counts.output(), back.outputTokens());
        assertEquals(counts.thinking(), back.outputTokensDetails().orElseThrow().thinkingTokens());
    }

    @ParameterizedTest
    @MethodSource("counts")
    void theOtherWayRoundIsTheSame(Counts counts) {
        Usage messages = messages(counts);
        Usage back = UsageTranslator.toMessages(responseOf(UsageTranslator.toResponses(messages)));
        assertEquals(messages.inputTokens(), back.inputTokens());
        assertEquals(messages.cacheReadInputTokens(), back.cacheReadInputTokens());
    }

    @org.junit.jupiter.api.Test
    void counterTheMessagesApiLeavesOutIsZero() {
        Usage bare = Usage.builder()
                .inputTokens(4)
                .outputTokens(2)
                .cacheCreation(Optional.empty())
                .cacheCreationInputTokens(Optional.empty())
                .cacheReadInputTokens(Optional.empty())
                .inferenceGeo(Optional.empty())
                .outputTokensDetails(Optional.empty())
                .serverToolUse(Optional.empty())
                .serviceTier(Optional.empty())
                .speed(Optional.empty())
                .build();
        ResponseUsage responses = UsageTranslator.toResponses(bare);
        assertEquals(4, responses.inputTokens());
        assertEquals(0, responses.inputTokensDetails().cachedTokens());
        assertEquals(0, responses.outputTokensDetails().reasoningTokens());
    }

    @org.junit.jupiter.api.Test
    void streamDeltaOverridesWhatItsStartSaidCounterByCounter() {
        Usage start = messages(new Counts(10, 3, 0, 1, 0));
        var end = MessageDeltaUsage.builder()
                .outputTokens(15)
                .cacheCreationInputTokens(Optional.empty())
                .cacheReadInputTokens(Optional.empty())
                .inputTokens(Optional.empty())
                .outputTokensDetails(
                        OutputTokensDetails.builder().thinkingTokens(6).build())
                .serverToolUse(Optional.empty())
                .build();
        ResponseUsage responses = UsageTranslator.toResponses(start, Optional.of(end));
        assertEquals(13, responses.inputTokens());
        assertEquals(3, responses.inputTokensDetails().cachedTokens());
        assertEquals(15, responses.outputTokens());
        assertEquals(6, responses.outputTokensDetails().reasoningTokens());
        assertEquals(28, responses.totalTokens());
    }

    @org.junit.jupiter.api.Test
    void cachedTokensAreCappedByTheInput() {
        var usage = ResponseUsage.builder()
                .inputTokens(5)
                .inputTokensDetails(ResponseUsage.InputTokensDetails.builder()
                        .cachedTokens(9)
                        .cacheWriteTokens(9)
                        .build())
                .outputTokens(1)
                .outputTokensDetails(ResponseUsage.OutputTokensDetails.builder()
                        .reasoningTokens(0)
                        .build())
                .totalTokens(6)
                .build();
        Usage messages = UsageTranslator.toMessages(responseOf(usage));
        assertEquals(0, messages.inputTokens());
        assertEquals(Optional.of(5L), messages.cacheReadInputTokens());
        assertEquals(Optional.of(0L), messages.cacheCreationInputTokens());
    }
}
