package com.epam.aidial.provider.translation;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;

/** What a translation leaves out of a request, named once at its end: one warning however many items there are. */
final class Dropped {

    private static final String MESSAGES_REQUEST =
            "Dropped from the Messages API request, which the Responses API has no equivalent of: {}";
    private static final String RESPONSES_REQUEST =
            "Dropped from the Responses API request, which the Messages API has no equivalent of: {}";

    private final List<String> items = new ArrayList<>();
    private final String message;

    private Dropped(String message) {
        this.message = message;
    }

    /** What a Messages API request leaves out when it is translated for the Responses API. */
    static Dropped fromMessagesRequest() {
        return new Dropped(MESSAGES_REQUEST);
    }

    /** What a Responses API request leaves out when it is translated for the Messages API. */
    static Dropped fromResponsesRequest() {
        return new Dropped(RESPONSES_REQUEST);
    }

    void add(String item) {
        if (!items.contains(item)) {
            items.add(item);
        }
    }

    void warn(Logger log) {
        if (!items.isEmpty()) {
            log.warn(message, items);
        }
    }
}
