package com.epam.aidial.provider.translation;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The tool names of one Responses request as the Messages API takes them, and back. A function's name goes through
 * {@link ToolNamesNormalizer}; a function of a namespace is flattened to {@code <namespace>__<name>},
 * and the answer says the namespace and the name again.
 *
 * <p>Known limitation: the flattening is not injective. Functions that flatten to one name, such as {@code b__c} of
 * namespace {@code a} and {@code c} of namespace {@code a__b}, share an upstream name, and the answer is mapped back to
 * the namespaced one declared last. A function out of any namespace that is named like a flattened one is mapped back
 * to the namespaced function.
 */
final class ToolNames {

    /** A tool call as the Responses API names it: the function, and the namespace it was declared in, if any. */
    record ResponsesToolName(String name, @Nullable String namespace) {}

    private static final String SEPARATOR = "__";

    private final ToolNamesNormalizer names = new ToolNamesNormalizer();
    private final Map<String, ResponsesToolName> namespaced = new HashMap<>();

    String toMessages(String name) {
        return names.normalize(name);
    }

    String toMessages(@Nullable String namespace, String name) {
        if (namespace == null || namespace.isEmpty()) {
            return toMessages(name);
        }
        String upstream = names.normalize(namespace + SEPARATOR + name);
        namespaced.put(upstream, new ResponsesToolName(name, namespace));
        return upstream;
    }

    ResponsesToolName toResponses(String upstreamName) {
        ResponsesToolName call = namespaced.get(upstreamName);
        return call != null ? call : new ResponsesToolName(names.restore(upstreamName), null);
    }
}
