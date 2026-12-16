package com.epam.aidial.provider.translation;

import java.util.List;

/** What the stream plumbing needs of a stream translator: the SSE text for each thing the upstream stream does. */
interface EventTranslator {

    List<String> onHeartbeat();

    List<String> onData(String data);

    List<String> onEnd();

    List<String> onFailure(Throwable cause);
}
