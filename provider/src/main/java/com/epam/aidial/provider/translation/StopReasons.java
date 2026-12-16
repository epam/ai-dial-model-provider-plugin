package com.epam.aidial.provider.translation;

import com.anthropic.models.messages.StopReason;
import com.openai.models.responses.Response;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Why an answer ended, in either API's words: Messages' stop reason, Responses' incomplete reason. */
final class StopReasons {

    private static final Logger log = LoggerFactory.getLogger(StopReasons.class);

    private StopReasons() {}

    /**
     * Empty for an answer that ended: {@code end_turn}, {@code stop_sequence}, {@code tool_use}. A turn that was paused
     * (the Responses API has nothing for it), or ran out of context, is cut by the output limit; a refusal is the
     * content filter, as {@link #toMessages} makes it a refusal.
     */
    static Optional<Response.IncompleteDetails.Reason> toResponses(Optional<StopReason> stopReason) {
        return stopReason.flatMap(reason -> switch (reason.value()) {
            case MAX_TOKENS, MODEL_CONTEXT_WINDOW_EXCEEDED ->
                Optional.of(Response.IncompleteDetails.Reason.MAX_OUTPUT_TOKENS);
            case PAUSE_TURN -> {
                log.warn("The message paused: the Responses API has no way to continue it, so it is incomplete");
                yield Optional.of(Response.IncompleteDetails.Reason.MAX_OUTPUT_TOKENS);
            }
            case REFUSAL -> Optional.of(Response.IncompleteDetails.Reason.CONTENT_FILTER);
            case END_TURN, STOP_SEQUENCE, TOOL_USE, _UNKNOWN -> Optional.empty();
        });
    }

    /** What the answer was cut by, if it was; else what it holds: a tool call, a refusal, or neither. */
    static StopReason toMessages(Response response, boolean hasToolCall, boolean isRefusal) {
        var cutBy = response.incompleteDetails()
                .flatMap(details -> details.reason())
                .flatMap(reason -> switch (reason.value()) {
                    case MAX_OUTPUT_TOKENS -> Optional.of(StopReason.MAX_TOKENS);
                    case CONTENT_FILTER -> Optional.of(StopReason.REFUSAL);
                    case MAX_MESSAGES, STEERED, _UNKNOWN -> Optional.<StopReason>empty();
                });
        if (cutBy.isPresent()) {
            return cutBy.get();
        }
        if (hasToolCall) {
            return StopReason.TOOL_USE;
        }
        return isRefusal ? StopReason.REFUSAL : StopReason.END_TURN;
    }
}
