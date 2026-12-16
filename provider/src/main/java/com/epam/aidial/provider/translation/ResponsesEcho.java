package com.epam.aidial.provider.translation;

import com.openai.models.Reasoning;
import com.openai.models.ResponsesModel;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.ResponseTextConfig;
import com.openai.models.responses.Tool;
import com.openai.models.responses.ToolChoiceOptions;
import java.util.List;
import java.util.Optional;

/**
 * What the Responses API says back of the request it answers ({@code instructions}, {@code tools}, {@code
 * tool_choice}, the sampling parameters, ...): the SDK requires 13 members of a {@code Response}, and clients read them
 * back. Read from the client's request before it is translated, so that a field of the wrong type is a 400, not a
 * failure of the answer.
 */
record ResponsesEcho(
        Optional<String> instructions,
        List<Tool> tools,
        Response.ToolChoice toolChoice,
        boolean parallelToolCalls,
        Optional<Double> temperature,
        Optional<Double> topP,
        Optional<Long> maxOutputTokens,
        Optional<Response.Metadata> metadata,
        Optional<Reasoning> reasoning,
        Optional<ResponseTextConfig> text,
        Optional<String> user) {

    static ResponsesEcho of(ResponseCreateParams.Body request) {
        return new ResponsesEcho(
                request.instructions(),
                request.tools().orElse(List.of()),
                request.toolChoice()
                        .map(choice -> ResponsesJson.convert(choice, Response.ToolChoice.class))
                        .orElseGet(() -> Response.ToolChoice.ofOptions(ToolChoiceOptions.AUTO)),
                request.parallelToolCalls().orElse(true),
                request.temperature(),
                request.topP(),
                request.maxOutputTokens(),
                request.metadata().map(metadata -> ResponsesJson.convert(metadata, Response.Metadata.class)),
                request.reasoning(),
                request.text(),
                userOf(request));
    }

    @SuppressWarnings("deprecation")
    private static Optional<String> userOf(ResponseCreateParams.Body request) {
        return request.user();
    }

    /** The answer so far: what a request always says, and the id, model and creation time of the answer. */
    Response.Builder response(String id, String model, long createdAt) {
        var response = Response.builder()
                .id(id)
                .createdAt((double) createdAt)
                .model(ResponsesModel.ofString(model))
                .error(Optional.empty())
                .incompleteDetails(Optional.empty())
                .instructions(instructions.map(Response.Instructions::ofString))
                .metadata(metadata)
                .parallelToolCalls(parallelToolCalls)
                .temperature(temperature)
                .topP(topP)
                .toolChoice(toolChoice)
                .tools(tools);
        maxOutputTokens.ifPresent(response::maxOutputTokens);
        reasoning.ifPresent(response::reasoning);
        text.ifPresent(response::text);
        user(response);
        return response;
    }

    @SuppressWarnings("deprecation")
    private void user(Response.Builder response) {
        user.ifPresent(response::user);
    }
}
