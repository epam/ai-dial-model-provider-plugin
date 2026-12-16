# Responses API over a Messages API upstream

A model whose upstream speaks only the Anthropic Messages API (Claude on Azure AI Foundry, Anthropic's own API, …) can be called with the OpenAI Responses API. The `openai` adapter looks at the upstream (`X-Upstream-Endpoint`) of each `POST /openai/v1/responses` and `POST /openai/v1/responses/input_tokens`:

| Endpoint | The route |
| --- | --- |
| has `/v1/messages` in it (and does not end in `/responses`) | translates the request for the Messages API, calls the upstream, and translates the answer back |
| anything else | the Responses route as it always was (it refuses an endpoint that is no Responses API) |

The same translation also runs as a service of DIAL Core, where the Messages call goes to DIAL Core itself (see [As a service of DIAL Core](#as-a-service-of-dial-core)). It is the mirror image of the [Messages API over a Responses API upstream](messages-to-responses-translation.md), built the same way.

**Nothing is stored between requests.** A response cannot be retrieved, deleted or cancelled afterwards, and a request cannot continue another (`previous_response_id`); a client keeps the conversation and sends it whole, reasoning included.

Contents: [As a service of DIAL Core](#as-a-service-of-dial-core), [The request](#the-request) (parts, turns, tools, thinking), [The answer](#the-answer), [Streaming](#streaming), [Token counting](#token-counting), [Cache affinity](#cache-affinity), [Failures](#failures), [Limitations](#limitations).

## As a service of DIAL Core

DIAL Core's *translator* contract lets a model's interface be served by a service: Core forwards the call to `<base URL>` and the exact path of the interface, and the service calls Core back, with the caller's key, for the API the model speaks. The process serves this at **`POST /anthropicMessages/openai/v1/responses`** (and `…/openai/responses`): configure the Responses interface of a model (`openaiResponses`) as a translator with the base URL `<this service>/anthropicMessages`.

| | |
| --- | --- |
| the call back | `POST <DIAL_URL>anthropic/v1/messages`. The `model` of its body is the deployment's name (`X-DIAL-DEPLOYMENT-ID`): DIAL Core routes the Messages API by the model |
| headers that go back | `api-key`, `x-dial-cache-policy`, `x-upstream-id`; any other is dropped |
| no `max_output_tokens` in the request | `400`: the service has no setting for a default (the plugin does) |
| `DIAL_URL` is not set | `500`, "Internal server error"; nothing is called |
| DIAL Core cannot be reached | `502`, "Failed to reach DIAL Core" |
| `GET`, `DELETE` of `…/responses/{id}`, `POST …/responses/{id}/cancel` | `404`, no response is stored |
| `…/responses/input_tokens`, any other path or method below the prefix | `404`, "Endpoint not supported" |

### As a plugin of DIAL Core

```json
{
  "plugins": {
    "responses-to-anthropic": {
      "pluginId": "translator",
      "settings": { "direction": "openaiResponsesToAnthropicMessages", "MAX_OUTPUT_TOKENS": 32000 }
    }
  }
}
```

and a translator of DIAL Core's whose `baseUrl` is `dial-plugin://responses-to-anthropic` (`"in": "openaiResponses"`, `"out": "anthropicMessages"`). The plugin calls DIAL Core in its own process, through the host of the request; the body and the headers of the call are those of the service. Its settings are the `direction` and **`MAX_OUTPUT_TOKENS`, which is required** for this direction (and refused for the other one): the Messages API requires a `max_tokens` and the Responses API does not require a `max_output_tokens`, so the setting is the `max_tokens` of a request that sets none. A request that sets one is not changed by it (except that a limit above what the model can write is lowered to it).

Everything below is the same translation, in the three ways of calling it.

## The request

| Responses API | Messages API |
| --- | --- |
| `model` | `model`, as sent (adapter); in Core mode the deployment's. A request without one is a `400` in the adapter mode |
| `instructions` | `system` |
| `input` (a string) | one `user` message |
| `input` (items) | `messages` (below) |
| `max_output_tokens` | `max_tokens`, lowered to what the model can write when it knows the model. Without it: `MAX_OUTPUT_TOKENS` (plugin) or a `400` |
| `temperature`, `top_p` | the same; dropped, with a warning, for a model that takes no sampling parameters (Claude 5) and while the model thinks (`temperature` other than 1, `top_p` under 0.95) |
| `stream` | `stream` |
| `service_tier` | `auto` is `auto`, `default` is `standard_only`, any other is dropped |
| `safety_identifier`, else `user` | `metadata.user_id`; dropped, not truncated, when longer than 256 characters |
| `text.format` of type `json_schema` | `output_config.format`: the schema (its `name`, `strict` and `description` are not sent). `json_object` is dropped, with a warning: the Messages API has no JSON mode |
| `tools`, `tool_choice`, `parallel_tool_calls`, `max_tool_calls` | see Tools |
| `reasoning` | see Thinking |
| `previous_response_id`, `conversation`, `prompt`, `background: true`, an `item_reference` | **`400`**: "… is not supported: the translator keeps no state" |
| `store`, `stream_options`, `prompt_cache_key`, `prompt_cache_retention` | ignored |
| `metadata`, `top_logprobs`, `truncation`, `context_management`, `text.verbosity`, `include` entries but `reasoning.encrypted_content` | dropped, with one warning in the log naming them |

Always sent: the automatic `cache_control: {"type": "ephemeral"}` (see [Cache affinity](#cache-affinity)).

### Input items

A turn is a run of items of one role. Anthropic needs the user and the assistant to take turns, so adjacent items of one role are one message, and each block remembers the item it came from.

| Item | Becomes |
| --- | --- |
| a message of role `user`, with or without `type` (`{"role":"user","content":"hi"}`), a string or parts | a `user` turn: a block per part |
| a message of role `assistant` (`output_text` and `refusal` parts, or a string) | an `assistant` turn: a `text` block per part; a refusal is its text |
| a message of role `system` or `developer` before anything else | the system prompt, after `instructions`, a text block each |
| a message of role `system` or `developer` once the conversation has started | in place, as hoisting it would change the prefix the cache is keyed on: a `system` message of its own where the model takes one (see [Limitations](#limitations)), else a text block `<system-reminder>…</system-reminder>` in the `user` turn |
| a `reasoning` item whose `encrypted_content` is this translator's wrapper for the deployment | the `thinking` (text and `signature`) or `redacted_thinking` block, in place, before what follows it |
| any other `reasoning` item | dropped (see [Reasoning items that are dropped](#reasoning-items-that-are-dropped)) |
| a `function_call` | a `tool_use` block of an `assistant` turn; `arguments` is the `input` (`{}` when empty; a `400` when it is not a JSON object) |
| a `function_call_output` | a `tool_result` block, **first** in its `user` turn (a user message after it goes after it): a string output is text, a list holds text, image and file parts; an empty one is `(no output)` |
| any other item (`web_search_call`, `file_search_call`, `computer_call`, `compaction`, …) | dropped, with a warning |

A `function_call` with no output after it, and an output with no call before it, are `400`s ("No tool output found for function call …"): so are they in the Responses API. Empty and blank text is nothing (Anthropic refuses blank text blocks). A `call_id` that is not `^[a-zA-Z0-9_-]{1,64}$` is replaced, in the call and its output, by an alias of that shape made of its characters and a digest: the Messages API takes `^[a-zA-Z0-9_-]+$` and documents no length limit, so the 64 is our own conservative cap.

### Parts

| Part | Block |
| --- | --- |
| `input_text` | `text` |
| `input_image`, a base64 data URL | `image`, `base64` (`image/jpeg`, `png`, `gif`, `webp`; another type is a `400`; `image/png` when the type is missing) |
| `input_image`, an `http(s)` URL | `image`, `url` |
| `input_file`, `file_data` of `application/pdf` (or no type) | `document`, base64 PDF, the `filename` as the `title` |
| `input_file`, `file_data` of text (`text/*`, JSON, `+json`, `+xml`) | `document`, a text source |
| `input_file`, `file_url` | `document`, `url` |
| `input_image` or `input_file` with a `file_id` | **`400`**: "Files uploaded via OpenAI Files API aren't supported." |
| an `input_file` of another type | `document`, base64 with the type as sent: the API says whether it reads it |
| anything else (audio) | dropped, with a warning |

`detail` of an image has no counterpart and is dropped.

### Tools

| Responses API | Messages API |
| --- | --- |
| a `function` tool | a custom tool: `name`, `description` (if not empty), `input_schema` the `parameters` (a missing one is `{"type":"object","properties":{}}`). **`strict` is not sent**: Anthropic's strict schemas are narrower than OpenAI's |
| a function of a `namespace` tool | a custom tool named `<namespace>__<name>`; a call to it says the namespace and the name again |
| `web_search`, `web_search_preview` | the built-in `web_search_20250305`, with `allowed_domains` of `filters` and the approximate `user_location`; `search_context_size` is dropped. A second web search is dropped |
| `max_tool_calls` | `max_uses` of the web search, when it is the only one; dropped, with a warning, otherwise |
| any other tool (`file_search`, `code_interpreter`, `computer`, `image_generation`, `mcp`, `shell`, `local_shell`, `apply_patch`, `custom`, `tool_search`) | **`400`**: dropped, the model would claim a capability it does not have |
| `tool_choice` `auto`, `required`, `none` | `auto`, `any`, `none` (`required` with no tool is a `400`; `none` with no tool is nothing) |
| `tool_choice` of a function | `{"type":"tool","name"}` (it must name a tool that is sent) |
| `tool_choice` `allowed_tools` | one tool and mode `required`: that tool; otherwise the `tools` are **restricted** to the allowed ones, with `auto` or `any` by the mode |
| `parallel_tool_calls: false` | `disable_parallel_tool_use: true` on the tool choice (an `auto` one is added when there is none) |

### Thinking

How a Claude model is asked to think depends on the model, so the translator keeps one table of them (`AnthropicModelCapabilities`: the model's name decides; an unknown name is the conservative case).

| Responses API | Messages API |
| --- | --- |
| `reasoning.effort: none` | `thinking: disabled`; a model that always thinks (Claude 5) cannot be told: dropped, with a warning |
| `low`, `medium`, `high`, `xhigh`, `max` | adaptive thinking and `output_config.effort`, for the models that think adaptively; for the older ones `thinking: enabled` with a token budget (2 048, 8 192, 16 384, 32 768, 49 152), kept under `max_tokens` (a limit of 1 024 or less leaves no budget: no thinking, with a warning). `minimal` is `low` |
| `reasoning.summary` (or `generate_summary`) | `thinking.display: summarized` |
| an effort but no summary | `thinking.display: omitted`: the text is not asked for |
| neither | no `thinking`: the deployment's default stays |

An effort that is not one the Messages API has a word for is a `400`. The Messages API refuses thinking in two cases, which the translator resolves by **dropping `thinking` for the request, with a warning**: when the input's last tool call does not start with a thinking block (see below), and when a tool is forced (`required`, a named function).

**Reasoning continuity.** Anthropic needs the `thinking` block, text and `signature`, sent back unchanged when the model thinks and used a tool. The Responses API has no place for it but the `reasoning` item. So the answer carries every thinking block as a `reasoning` item whose `summary` is the thinking text and whose `encrypted_content` is, for a `thinking` block:

```json
{
  "dial_translator_reasoning_wrapper": {
    "version": 1,
    "interface": "anthropicMessages",
    "model": "claude-x",
    "thinking": "…",
    "signature": "…"
  }
}
```

and for a `redacted_thinking` block:

```json
{
  "dial_translator_reasoning_wrapper": {
    "version": 1,
    "interface": "anthropicMessages",
    "model": "claude-x",
    "redacted": "<data>"
  }
}
```

`interface` names the API that produced what is inside, and a wrapper without it, or with another value, is not replayed. `model` is the deployment that signed the block: a wrapper of another one is not replayed either (see below). The item is sent **always**, whether or not `include` asks for it: the next turn is not valid without it. A client that sends the item back gets the block back in place.

#### Reasoning items that are dropped

A `reasoning` item whose `encrypted_content` is not a wrapper of **this deployment** is dropped from the request, its summary with it, with nothing but a debug line in the log: an OpenAI item (a conversation that was answered by a GPT model before), a wrapper of another deployment (signatures do not carry across models or clouds), an item without `encrypted_content` (a client that rewrote its history, or one that sends `item_reference`s). If it leaves the last tool call without a thinking block, thinking is dropped for the request (above), so the model answers instead of the API refusing. To keep reasoning across turns, send the `reasoning` items back exactly as they came.

## The answer

The response is the OpenAI SDK's `Response`, written as the SDK writes it. The Messages API says nothing of most of its members, so **the request is echoed**, as the Responses API does: `instructions`, `tools`, `tool_choice`, `parallel_tool_calls`, `temperature`, `top_p`, `max_output_tokens` (the client's, not the default), `metadata`, `reasoning`, `text`, `user`. `error` and `incomplete_details` are `null` unless set. The SDK also writes `"access_programs": null`, which the real API does not send; clients ignore it.

- `id` is the message's; `created_at` the time of the answer; `model` the deployment's name, `X-DIAL-DEPLOYMENT-ID`, whatever model the request names (without the header the request is a `500`).
- `output` is, in order: a `message` item per `text` block (one `output_text`, its `citations` of a web search as `url_citation` annotations over the whole text; two text blocks are two items), a `reasoning` item per thinking block, a `function_call` per `tool_use` (`arguments` the `input` as compact JSON), a `web_search_call` per web search (`server_tool_use` and its result: the query and the URLs found). An answer with no content has `output: []`. Item ids are `msg_`, `fc_`, `rs_`, `ws_` and the message's id and the item's place.
- `status`: `completed`, except `incomplete` for `max_tokens` (`incomplete_details.reason` `max_output_tokens`), `refusal` (`content_filter`), `pause_turn` and `model_context_window_exceeded` (`max_output_tokens`, the nearest word; `pause_turn` means the turn is not finished and the client cannot continue it: the server tool blocks are not carried).
- `usage` counts as OpenAI does: `input_tokens` **includes** what the cache read and wrote, which the Messages API's leaves out (`input_tokens_details.cached_tokens` is the reads, `cache_write_tokens` the writes), `output_tokens_details.reasoning_tokens` is the thinking tokens, `total_tokens` the sum. A counter the Messages API leaves out is 0.
- A block this page does not list (an MCP tool use, a code execution, an unknown one) is dropped, with a warning.

## Streaming

With `stream: true` the answer is a Responses API event stream, each event `event: <type>` and one line of compact JSON as `data:`, with a `sequence_number` that only grows.

- `response.created` and `response.in_progress` come first, when the message starts; nothing is said before.
- A text block is a `message` item (`output_item.added`), its `content_part.added`, `output_text.delta`s, then `output_text.done`, `content_part.done`, `output_item.done` when the block ends: **an item is closed when its block ends**, and a second text block is a new item.
- A thinking block is a `reasoning` item with a summary part; its text is `reasoning_summary_text.delta`s; the wrapper in `encrypted_content` comes only with `output_item.done`, when the signature is known. `redacted_thinking` is an item added and done at once.
- A tool use is a `function_call` item whose `function_call_arguments.delta`s are the argument fragments; at the end `function_call_arguments.done` has the whole text, `{}` when there was none.
- A web search is a `web_search_call` item with `in_progress`, `searching` and `completed` events.
- `message_stop` ends the stream with `response.completed` or `response.incomplete`, whose `response` is the **whole** response, every output item and the usage (input from the start of the message, output tokens of the last delta).
- The Messages API's `ping` is an SSE comment line (`: ping`), never before `response.created`. Responses has no `[DONE]`.

**What goes wrong in a stream** is one `response.failed` event (the response being `200` already), and the stream ends:

| What | `error.code`, message |
| --- | --- |
| an `error` event of the upstream | `rate_limit_exceeded` for `rate_limit_error`, `invalid_request_error`, else `server_error`; the upstream's message |
| the stream ends without `message_stop` | `server_error`, "The Messages API stream ended before the message completed" |
| an event that is not JSON, or has a field the translator reads of the wrong type; the connection breaks | `server_error`, "Internal server error"; the detail is logged |

An upstream that answers a stream request with an error status gets the same error answer as for a request that is not streamed. A client that goes away ends the upstream call.

## Token counting

`POST …/responses/input_tokens` is translated like a request, less what `count_tokens` does not take (`max_tokens`, the sampling parameters, `stream`, `metadata`, `service_tier`, `cache_control`), and sent to `POST …/messages/count_tokens`; the answer is `{"object":"response.input_tokens","input_tokens":N}`. It needs no `max_output_tokens`. Only the adapter serves it: DIAL Core has no such route for a deployment, so a translator never receives it.

## Cache affinity

DIAL Core can ask a model for cache affinity: it sends `X-Dial-Cache-Breakpoint-Path`, a position in the body it sent, and the model answers with the position where its cache ends and when it expires. Anthropic caches only where it is told, so **the translator always asks for it**, with the top-level automatic `cache_control` (which costs a cache write on a request nobody repeats), and the upstream says where the cache ends as a position of the Messages body. The translator turns that position into one of the Responses body the client sent, **when the client asked** (the request carried the header):

| Messages body | Responses body |
| --- | --- |
| `tools[k]` | `tools[i]`, the tool of the request it came from (a dropped or restricted tool does not shift it) |
| `system[k]` | `instructions[0]` for the instructions, else `input[i]` of the system message it came from |
| `messages[j].content[k]` | `input[i]`, the item the block came from; a block of no item is the nearest one before it |

A position that names nothing is left out, with its expiry, and a warning. The expiry is passed through. The position of the request is not sent upstream. `prompt_cache_key` and `prompt_cache_retention` are ignored.

## Failures

Everything the client sees is in the OpenAI API's error body, `{"error":{"message","type","param","code"}}`.

- The upstream answers with a status of 400 or more: the same status. The message is its `error.message` (the Messages API's, or DIAL Core's), else its text, else "The Messages API handler answered <status>"; cut to 1 024 characters. Its headers go on (`Retry-After` included; in the adapter mode only the headers the Messages route keeps), `Content-*` not. `type`: `401` `authentication_error`, `403` `permission_error`, `404` `not_found_error`, `429` `rate_limit_error`, any other 4xx `invalid_request_error`, else `server_error`. `code`: `rate_limit_exceeded` for `429`, `invalid_api_key` for `401`, `context_length_exceeded` for a `400` that says the prompt is too long.
- A request that cannot be translated is a `400` with the reason: not JSON, a field of the wrong type, a stateful member, a file of the Files API, a tool the Messages API has no counterpart of, a call without its output.
- The upstream's answer is not a Messages API message: a `500` with the message "Internal server error"; the detail is logged, never sent.

## Limitations

- **Stateless**: no `previous_response_id`, `conversation`, `item_reference`, stored `prompt`, `background`; a response cannot be retrieved, deleted or cancelled. `store` is accepted and echoed, but nothing is stored.
- **Only function tools and the web search** reach the model: `file_search`, `code_interpreter`, `computer`, `image_generation`, `mcp`, `tool_search` and the freeform and shell tools of agents (`custom`, `shell`, `local_shell`, `apply_patch`) are a `400`. A client that sends them together with its functions (Codex, for one) must not. *Not yet implemented*: mapping the freeform and shell tools to functions.
- **`MAX_OUTPUT_TOKENS`** is required of the plugin entry; the service and the adapter have none, so a request there must carry `max_output_tokens`.
- Thinking is switched on by the model's name. A model the table does not know is asked adaptively; one that only thinks with a budget is refused by its upstream. `minimal` is `low`; `xhigh` and `max` are sent as asked.
- **Reasoning items that this translator did not wrap are dropped** with their summary (above); a conversation that moves between deployments loses its reasoning, and the thinking of its last tool call is dropped.
- `strict` is not forwarded; `text.format` `name`, `strict` and `description` are not sent; `json_object` is not supported.
- A system or developer message after the conversation has started is a `system` message only where [the Messages API takes one](https://platform.claude.com/docs/en/build-with-claude/mid-conversation-system-messages): on Fable and Mythos 5 and later, Opus 4.8 and later, Sonnet and Haiku 5.5 and later (by the model's name; a name the table does not know takes none), right after a user turn and before an assistant turn or the end. Anywhere else it is a `<system-reminder>` text block in the user turn. Sonnet and Haiku may ignore a system message that follows a tool result, so there it is a reminder too.
- Citations of a web search carry no offsets (Anthropic gives none): each spans the whole text.
- `pause_turn` is an incomplete response the client cannot continue.
- Prompt caching is always requested: a request nobody repeats pays Anthropic's cache write.
- The Messages API's `thinking.display` `omitted` is used when no summary is asked: the reasoning item then has an empty summary, but still the wrapper.
- `count_tokens` is available in the adapter only.
- Nothing is verified against every cloud: Foundry is exercised by the integration tests; Bedrock and Vertex AI serve the Responses route by this translation, but are not exercised by it.
