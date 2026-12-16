package com.epam.aidial.provider.translation;

import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.BetaToolChoice;
import com.anthropic.models.beta.messages.BetaToolChoiceAny;
import com.anthropic.models.beta.messages.BetaToolChoiceAuto;
import com.anthropic.models.beta.messages.BetaToolChoiceNone;
import com.anthropic.models.beta.messages.BetaToolChoiceTool;
import com.anthropic.models.beta.messages.BetaToolUnion;
import com.anthropic.models.beta.messages.BetaUserLocation;
import com.anthropic.models.beta.messages.BetaWebSearchTool20250305;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.responses.FunctionTool;
import com.openai.models.responses.NamespaceTool;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.Tool;
import com.openai.models.responses.ToolChoiceAllowed;
import com.openai.models.responses.ToolChoiceOptions;
import com.openai.models.responses.ToolChoiceTypes;
import com.openai.models.responses.WebSearchTool;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The tools of a Responses request, its {@code tool_choice} and what depends on them, as the Messages API takes them.
 * A function is a custom tool, the web search the built-in one, a namespace its functions. Any other tool has nothing
 * the Messages API could run, so it is a 400: dropped, the model would claim a capability it does not have.
 */
final class MessagesTools {

    static final String WEB_SEARCH = "web_search";

    /** A tool of the Messages request, and the tool of the Responses request it comes from. */
    record Entry(String name, boolean webSearch, int source, BetaToolUnion tool) {}

    record Result(List<Entry> tools, Optional<BetaToolChoice> choice) {}

    private final ToolNames names;
    private final Dropped dropped;

    MessagesTools(ToolNames names, Dropped dropped) {
        this.names = names;
        this.dropped = dropped;
    }

    /**
     * @throws InvalidRequestException for a tool or a tool choice the Messages API has no counterpart of
     */
    Result toMessages(ResponseCreateParams.Body request) {
        List<Tool> sent = request.tools().orElse(List.of());
        List<Entry> tools = tools(sent, request.maxToolCalls());
        Optional<BetaToolChoice> choice = Optional.empty();
        boolean parallel = request.parallelToolCalls().orElse(true);
        if (request.toolChoice().isPresent()) {
            ChoiceResult resolved = choiceOf(request.toolChoice().get(), tools, parallel);
            tools = resolved.tools();
            choice = resolved.choice();
        } else if (!parallel && !tools.isEmpty()) {
            choice = Optional.of(BetaToolChoice.ofAuto(
                    BetaToolChoiceAuto.builder().disableParallelToolUse(true).build()));
        }
        return new Result(tools, choice);
    }

    private List<Entry> tools(List<Tool> sent, Optional<Long> maxToolCalls) {
        var tools = new ArrayList<Entry>();
        for (var i = 0; i < sent.size(); i++) {
            Tool tool = sent.get(i);
            if (tool == null) {
                throw new InvalidRequestException("tools[" + i + "]: must be an object");
            }
            // The raw type is switched on, not Tool.accept(Visitor): the SDK matches the 14 fixed types, and files
            // everything else, a missing type included, under its web search variants, whose type has no fixed value
            String type = ResponsesJson.getType(tool._json().orElse(null));
            switch (type) {
                case "function" -> tools.add(function(tool.asFunction(), i, null));
                case "namespace" -> namespace(tool.asNamespace(), i, tools);
                case String t when t.startsWith(WEB_SEARCH) -> webSearch(tool, i, tools);
                default ->
                    throw new InvalidRequestException(
                            "Tool of type " + type + " is not supported: the Messages API has no counterpart of it.");
            }
        }
        long searches = tools.stream().filter(Entry::webSearch).count();
        if (maxToolCalls.isPresent()) {
            if (searches == 1) {
                // the cap of all built-in tools is the cap of the web search when it is the only one
                replaceWebSearch(tools, maxToolCalls.get());
            } else {
                dropped.add("max_tool_calls: it has no counterpart but the cap of one web search");
            }
        }
        return tools;
    }

    private void replaceWebSearch(List<Entry> tools, long maxUses) {
        for (var i = 0; i < tools.size(); i++) {
            Entry entry = tools.get(i);
            if (entry.webSearch()) {
                var search = entry.tool().asWebSearchTool20250305();
                var tool = BetaToolUnion.ofWebSearchTool20250305(
                        search.toBuilder().maxUses(maxUses).build());
                tools.set(i, new Entry(entry.name(), true, entry.source(), tool));
            }
        }
    }

    private Entry function(FunctionTool function, int source, String namespace) {
        String name = names.toMessages(namespace, function.name());
        var tool = BetaTool.builder().name(name).inputSchema(schema(function));
        function.description().filter(d -> !d.isEmpty()).ifPresent(tool::description);
        return new Entry(name, false, source, BetaToolUnion.ofBetaTool(tool.build()));
    }

    private static BetaTool.InputSchema schema(FunctionTool function) {
        return function.parameters()
                .map(parameters -> MessagesJson.convert(parameters, BetaTool.InputSchema.class).toBuilder()
                        .type(JsonValue.from("object"))
                        .build())
                .orElseGet(() -> BetaTool.InputSchema.builder()
                        .properties(BetaTool.InputSchema.Properties.builder().build())
                        .build());
    }

    private void namespace(NamespaceTool namespace, int source, List<Entry> tools) {
        for (var inner : namespace.tools()) {
            if (inner.function().isEmpty()) {
                throw new InvalidRequestException(
                        "Tool of type custom (in the namespace " + namespace.name() + ") is not supported.");
            }
            FunctionTool function = ResponsesJson.convert(inner.asFunction(), FunctionTool.class);
            tools.add(function(function, source, namespace.name()));
        }
    }

    private void webSearch(Tool tool, int source, List<Entry> tools) {
        if (tools.stream().anyMatch(Entry::webSearch)) {
            dropped.add("a second web search tool");
            return;
        }
        var search = BetaWebSearchTool20250305.builder();
        tool.webSearch().ifPresent(web -> {
            web.filters()
                    .flatMap(WebSearchTool.Filters::allowedDomains)
                    .filter(domains -> !domains.isEmpty())
                    .ifPresent(search::allowedDomains);
            web.userLocation()
                    .ifPresent(l -> search.userLocation(location(l.city(), l.country(), l.region(), l.timezone())));
        });
        tool.webSearchPreview().ifPresent(web -> web.userLocation()
                .ifPresent(l -> search.userLocation(location(l.city(), l.country(), l.region(), l.timezone()))));
        tools.add(new Entry(WEB_SEARCH, true, source, BetaToolUnion.ofWebSearchTool20250305(search.build())));
    }

    private static BetaUserLocation location(
            Optional<String> city, Optional<String> country, Optional<String> region, Optional<String> timezone) {
        var location = BetaUserLocation.builder();
        city.ifPresent(location::city);
        country.ifPresent(location::country);
        region.ifPresent(location::region);
        timezone.ifPresent(location::timezone);
        return location.build();
    }

    private record ChoiceResult(List<Entry> tools, Optional<BetaToolChoice> choice) {}

    private ChoiceResult choiceOf(ResponseCreateParams.ToolChoice choice, List<Entry> tools, boolean parallel) {
        try {
            return choice(choice, tools, parallel);
        } catch (OpenAIInvalidDataException e) {
            throw new InvalidRequestException("tool_choice: this kind of tool choice is not supported");
        }
    }

    private ChoiceResult choice(ResponseCreateParams.ToolChoice choice, List<Entry> tools, boolean parallel) {
        if (choice.isOptions()) {
            return options(choice.asOptions(), tools, parallel);
        }
        if (choice.isFunction()) {
            return named(names.toMessages(choice.asFunction().name()), tools, parallel);
        }
        if (choice.isTypes()) {
            return named(webSearchName(choice.asTypes()), tools, parallel);
        }
        if (choice.isAllowed()) {
            return allowed(choice.asAllowed(), tools, parallel);
        }
        throw new InvalidRequestException("tool_choice: this kind of tool choice is not supported");
    }

    private ChoiceResult options(ToolChoiceOptions options, List<Entry> tools, boolean parallel) {
        return switch (options.value()) {
            case NONE ->
                new ChoiceResult(
                        tools,
                        tools.isEmpty()
                                ? Optional.empty()
                                : Optional.of(BetaToolChoice.ofNone(
                                        BetaToolChoiceNone.builder().build())));
            case AUTO -> modeChoice(tools, false, parallel);
            case REQUIRED -> modeChoice(tools, true, parallel);
            case _UNKNOWN ->
                throw new InvalidRequestException("tool_choice: " + options.asString() + " is not supported");
        };
    }

    private static ChoiceResult modeChoice(List<Entry> tools, boolean required, boolean parallel) {
        if (tools.isEmpty()) {
            if (required) {
                throw new InvalidRequestException("tool_choice: required, but no tool is sent");
            }
            return new ChoiceResult(tools, Optional.empty());
        }
        return new ChoiceResult(tools, Optional.of(required ? any(parallel) : auto(parallel)));
    }

    private static String webSearchName(ToolChoiceTypes types) {
        return switch (types.type().value()) {
            case WEB_SEARCH_PREVIEW -> WEB_SEARCH;
            default ->
                throw new InvalidRequestException("tool_choice: " + types.type().asString() + " is not supported");
        };
    }

    private ChoiceResult named(String name, List<Entry> tools, boolean parallel) {
        if (tools.stream().noneMatch(entry -> entry.name().equals(name))) {
            throw new InvalidRequestException("tool_choice: names a tool that is not sent, or not supported");
        }
        return new ChoiceResult(tools, Optional.of(tool(name, parallel)));
    }

    private ChoiceResult allowed(ToolChoiceAllowed allowed, List<Entry> tools, boolean parallel) {
        Set<String> allowedNames = new HashSet<>();
        for (var tool : allowed.tools()) {
            allowedNames.add(allowedName(tool));
        }
        boolean required =
                switch (allowed.mode().value()) {
                    case REQUIRED -> true;
                    case AUTO -> false;
                    case _UNKNOWN ->
                        throw new InvalidRequestException(
                                "tool_choice: the mode " + allowed.mode().asString() + " is not supported");
                };
        if (required && allowedNames.size() == 1) {
            return named(allowedNames.iterator().next(), tools, parallel);
        }
        List<Entry> kept =
                tools.stream().filter(e -> allowedNames.contains(e.name())).toList();
        if (kept.isEmpty()) {
            if (required) {
                throw new InvalidRequestException("tool_choice: allows no tool that is sent");
            }
            return new ChoiceResult(kept, Optional.empty());
        }
        return new ChoiceResult(kept, Optional.of(required ? any(parallel) : auto(parallel)));
    }

    @SuppressWarnings("deprecation")
    private String allowedName(ToolChoiceAllowed.Tool tool) {
        String type =
                ResponsesJson.string(tool._additionalProperties().get("type")).orElse("(none)");
        return switch (type) {
            case "function" ->
                names.toMessages(
                        ResponsesJson.string(tool._additionalProperties().get("name"))
                                .orElseThrow(() ->
                                        new InvalidRequestException("tool_choice: an allowed function has no name")));
            case String t when t.startsWith(WEB_SEARCH) -> WEB_SEARCH;
            default ->
                throw new InvalidRequestException("tool_choice: an allowed tool of type " + type + " is not supported");
        };
    }

    private static BetaToolChoice auto(boolean parallel) {
        var auto = BetaToolChoiceAuto.builder();
        if (!parallel) {
            auto.disableParallelToolUse(true);
        }
        return BetaToolChoice.ofAuto(auto.build());
    }

    private static BetaToolChoice any(boolean parallel) {
        var any = BetaToolChoiceAny.builder();
        if (!parallel) {
            any.disableParallelToolUse(true);
        }
        return BetaToolChoice.ofAny(any.build());
    }

    private static BetaToolChoice tool(String name, boolean parallel) {
        var tool = BetaToolChoiceTool.builder().name(name);
        if (!parallel) {
            tool.disableParallelToolUse(true);
        }
        return BetaToolChoice.ofTool(tool.build());
    }
}
