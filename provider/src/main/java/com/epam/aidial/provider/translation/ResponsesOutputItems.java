package com.epam.aidial.provider.translation;

import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseFunctionWebSearch;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputText;
import com.openai.models.responses.ResponseReasoningItem;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The output items of a Responses answer as the OpenAI SDK's models: the one source of the items of a whole answer and
 * of the items a stream opens and closes. The mirror of {@link MessagesBlocks}.
 */
final class ResponsesOutputItems {

    private ResponsesOutputItems() {}

    static ResponseOutputText text(String text, List<ResponseOutputText.Annotation> annotations) {
        return ResponseOutputText.builder().text(text).annotations(annotations).build();
    }

    static ResponseOutputText.Annotation urlCitation(String url, String title, long start, long end) {
        return ResponseOutputText.Annotation.ofUrlCitation(ResponseOutputText.Annotation.UrlCitation.builder()
                .url(url)
                .title(title)
                .startIndex(start)
                .endIndex(end)
                .build());
    }

    static ResponseOutputMessage message(
            String id, List<ResponseOutputText> parts, ResponseOutputMessage.Status status) {
        var message = ResponseOutputMessage.builder().id(id).status(status).content(List.of());
        parts.forEach(message::addContent);
        return message.build();
    }

    /** The thinking text is the summary; the whole block, to be replayed, is the {@code encrypted_content}. */
    static ResponseReasoningItem reasoning(
            String id,
            String thinking,
            Optional<MessagesReasoningWrapper> wrapper,
            ResponseReasoningItem.Status status) {
        var item = ResponseReasoningItem.builder().id(id).summary(List.of()).status(status);
        if (!thinking.isEmpty()) {
            item.addSummary(
                    ResponseReasoningItem.Summary.builder().text(thinking).build());
        }
        wrapper.ifPresent(w -> item.encryptedContent(w.encode()));
        return item.build();
    }

    static ResponseFunctionToolCall functionCall(
            String id, String callId, String name, String arguments, ResponseFunctionToolCall.Status status) {
        return functionCall(id, callId, name, null, arguments, status);
    }

    static ResponseFunctionToolCall functionCall(
            String id,
            String callId,
            String name,
            @Nullable String namespace,
            String arguments,
            ResponseFunctionToolCall.Status status) {
        var call = ResponseFunctionToolCall.builder()
                .id(id)
                .callId(callId)
                .name(name)
                .arguments(arguments)
                .status(status);
        if (namespace != null) {
            call.namespace(namespace);
        }
        return call.build();
    }

    @SuppressWarnings("deprecation")
    static ResponseFunctionWebSearch webSearch(
            String id, String query, List<String> sources, ResponseFunctionWebSearch.Status status) {
        var search = ResponseFunctionWebSearch.Action.Search.builder().query(query);
        sources.forEach(url -> search.addSource(ResponseFunctionWebSearch.Action.Search.Source.builder()
                .url(url)
                .build()));
        return ResponseFunctionWebSearch.builder()
                .id(id)
                .status(status)
                .action(search.build())
                .build();
    }
}
