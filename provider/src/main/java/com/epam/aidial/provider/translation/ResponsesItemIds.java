package com.epam.aidial.provider.translation;

/**
 * The ids of the output items of a Responses answer, made of the id of the Messages answer and the item's place in the
 * output, so that a whole answer and a streamed one name the same item the same way.
 */
final class ResponsesItemIds {

    private final String core;

    ResponsesItemIds(String messageId) {
        this.core = messageId.replaceFirst("^(?:msg|resp)_", "");
    }

    String message(int outputIndex) {
        return "msg_" + core + "_" + outputIndex;
    }

    String functionCall(int outputIndex) {
        return "fc_" + core + "_" + outputIndex;
    }

    String reasoning(int outputIndex) {
        return "rs_" + core + "_" + outputIndex;
    }

    String webSearch(int outputIndex) {
        return "ws_" + core + "_" + outputIndex;
    }
}
