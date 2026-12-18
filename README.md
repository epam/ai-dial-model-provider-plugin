<h1 align="center">
  DIAL Model Provider Plugin
</h1>
<p align="center">
  <p align="center">
  <a href="https://dialx.ai/">
    <img src="https://dialx.ai/logo/dialx_logo.svg" alt="About DIALX">
  </a>
</p>
<h4 align="center">
  <a href="https://discord.gg/ukzj9U9tEe">
    <img src="https://img.shields.io/static/v1?label=DIALX%20Community%20on&message=Discord&color=blue&logo=Discord&style=flat-square" alt="Discord">
  </a>
</h4>

A [DIAL Core plugin](https://github.com/epam/ai-dial-core/blob/development/docs/dynamic-settings/plugins.md) that
forwards model requests to the LLM APIs of the clouds. It runs inside DIAL Core, with no extra HTTP hop.

| API | DIAL Core interface | Upstreams |
|---|---|---|
| Anthropic Messages (`/v1/messages`, `/count_tokens`) | `anthropicMessages` | Anthropic API, Azure AI Foundry, Vertex AI, Bedrock |
| OpenAI Responses (create, retrieve, delete, cancel, `input_tokens`) | `openaiResponses` | OpenAI, Azure OpenAI, Vertex AI, Bedrock Mantle and Runtime, Alibaba Cloud |
| OpenAI Decisions (`/v1/decisions`) | `openaiDecisions` | OpenAI, Azure OpenAI |
| TypeSafe System One (`/v1/systemone`) | `typesafeSystemOne` | TypeSafe, Microsoft Foundry, Databricks |
| Gemini Decisions (`/v1beta/decisions`) | `geminiDecisions` | Vertex AI, Gemini API |

Which model and API each cloud serves (a cell links to its configuration):

| Cloud | Claude: Messages API | GPT: Responses API | GPT: Messages API |
|---|---|---|---|
| AWS Bedrock | [✅ invoke-model, Mantle](#bedrock) | [✅ Mantle, Runtime](#gpt-on-bedrock) | [✅ translated](#gpt-on-bedrock) |
| Google Vertex AI | [✅](#vertex-ai) | [✅](#gpt-on-vertex-ai) | [✅ translated](#gpt-on-vertex-ai) |
| Azure | [✅ AI Foundry](#openai) | [✅ Azure OpenAI](#openai) | [✅ translated](#auto-translation) |
| OpenAI | — | [✅](#openai) | [✅ translated](#auto-translation) |
| Anthropic API | [✅](#openai) | — | — |
| Alibaba Cloud | — | [✅ Qwen](#openai) | [✅ translated](#auto-translation) |

Requests go upstream as they are. Only the model name in the URL, the provider's version field, the credentials and
unsupported beta flags change. The one exception: a model that only speaks one of the two APIs can also be called with
the other, which the plugin translates: the Anthropic Messages API for a
[Responses model](#anthropic-messages-api-to-openai-responses-api), the OpenAI Responses API for a
[Messages model](#openai-responses-api-to-anthropic-messages-api).

> [!WARNING]
> Preview. Not yet proven in production. Settings, packaging and DIAL Core's plugin API may change between releases.
> A plugin jar is built for one DIAL Core version.

- [Plugins](#plugins)
  - [Model providers](#model-providers)
    - [Bedrock](#bedrock)
    - [Vertex AI](#vertex-ai)
      - [Gemini Decisions API](#gemini-decisions-api)
    - [OpenAI](#openai)
      - [GPT on Bedrock](#gpt-on-bedrock)
      - [GPT on Vertex AI](#gpt-on-vertex-ai)
      - [Decisions API](#decisions-api)
      - [TypeSafe System One API](#typesafe-system-one-api)
    - [Shared settings](#shared-settings)
  - [Translators](#translators)
    - [Anthropic Messages API to OpenAI Responses API](#anthropic-messages-api-to-openai-responses-api)
    - [OpenAI Responses API to Anthropic Messages API](#openai-responses-api-to-anthropic-messages-api)
- [Deployment](#deployment)
  - [Image](#image)
  - [Plugin entries](#plugin-entries)
  - [Models](#models)
- [Limitations](#limitations)
- [Development](#development)
  - [Standalone service](#standalone-service)

## Plugins

The jar carries two DIAL Core plugins, which an entry of `plugins` in the DIAL Core config names by `pluginId`:

| `pluginId` | An entry serves |
|---|---|
| `model-provider` | The requests of a model's interface, sent to a cloud. Its `adapter` setting says which cloud |
| `translator` | The requests of a [DIAL Core translator](https://github.com/epam/ai-dial-core/blob/development/docs/dynamic-settings/translators.md), converted to another API |

### Model providers

An entry of the `model-provider` plugin has an `adapter`: `bedrock`, `vertexai` or `openai`. A model points its
interfaces at the entry with `"baseUrl": "dial-plugin://<entry name>"` (an interface can have its own `base_url`
instead), and its `upstreams` say where the request goes and how it
is authorized:

- `id` is required on every upstream. A call to an upstream without one answers `503` "Upstream is missing required id".
- `interfaces` lists the APIs the upstream serves, each with the whole URL as its `endpoint`. A call on an API the
  upstream does not list answers `502` "No route". DIAL Core still reads the older flat `endpoint` and
  `responsesEndpoint`, which the examples here do not use.
- `key` is the API key or token, the value itself: DIAL Core does not expand `${...}` in its config. Without a key the
  adapter uses the credentials of the cloud (see each adapter below).
- `extraData` is a JSON object the adapter reads (region, project, ...). `secretExtraData` takes the same members for
  credentials, and DIAL Core merges the two.
- An upstream with no URL (Bedrock, Vertex AI) is still needed: it holds the `extraData`. A model with no upstream
  answers `500`.
- A model with several upstreams is balanced by DIAL Core over them.
- `overrideName` of the model is the model name in the cloud.

Every config below is a piece to merge into the DIAL Core config. Open the ones you need.

#### Bedrock

Claude on Amazon Bedrock, or on the Anthropic API, through the Messages API (`anthropicMessages`).

**Plugin entry**, with the region of the upstreams that name none:

<details>
<summary>DIAL Core config: Bedrock plugin entry (us-east-1)</summary>

```json
{
  "plugins": {
    "model-provider-bedrock": {
      "pluginId": "model-provider",
      "settings": { "adapter": "bedrock", "AWS_DEFAULT_REGION": "us-east-1" }
    }
  }
}
```

</details>

**Upstreams.** The adapter decides by the upstream:

| Upstream | Upstream declaration | Credentials |
|---|---|---|
| Bedrock, invoke-model | no `key`; `extraData.region` | The AWS default chain of DIAL Core's environment: `AWS_*` variables, `AWS_PROFILE`, web identity, instance role |
| Bedrock, static keys | no `key`; `secretExtraData.aws_access_key_id`, `aws_secret_access_key`, `aws_session_token` | Those keys |
| Bedrock, assumed role | no `key`; `extraData.aws_assume_role_arn` | The role, assumed with the credentials of the default chain. Static keys, if any are set, win and the role is ignored |
| Bedrock, Mantle | no `key`; `extraData.claude_client`: `mantle` | As for invoke-model. The default client is `legacy` (invoke-model) |
| Anthropic API | `key` | The key. The URL is `ANTHROPIC_BASE_URL` |

`count_tokens` answers `404` on invoke-model. Static keys of the settings are cleared for an upstream by `null` for the
three `aws_*` key members of its `extraData`, which a role needs when DIAL Core's environment has keys.

<details>
<summary>DIAL Core config: Claude on Bedrock, two upstreams (us-east-1, us-west-2), AWS credentials of the environment</summary>

```json
{
  "models": {
    "claude-sonnet-bedrock": {
      "type": "chat",
      "displayName": "Claude Sonnet (Bedrock)",
      "overrideName": "global.anthropic.claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-bedrock",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        { "id": "bedrock-us-east", "extraData": { "region": "us-east-1" } },
        { "id": "bedrock-us-west", "extraData": { "region": "us-west-2" } }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: Claude on Bedrock with static keys, an assumed role and Mantle; Claude on the Anthropic API</summary>

```json
{
  "models": {
    "claude-sonnet-bedrock-keys": {
      "type": "chat",
      "overrideName": "global.anthropic.claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-bedrock",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "bedrock-keys",
          "extraData": { "region": "us-east-1" },
          "secretExtraData": {
            "aws_access_key_id": "<AWS access key id>",
            "aws_secret_access_key": "<AWS secret access key>",
            "aws_session_token": "<AWS session token, if the keys are temporary>"
          }
        }
      ]
    },
    "claude-sonnet-bedrock-role": {
      "type": "chat",
      "overrideName": "global.anthropic.claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-bedrock",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "bedrock-role",
          "extraData": {
            "region": "us-east-1",
            "aws_assume_role_arn": "arn:aws:iam::123456789012:role/bedrock-invoke"
          }
        }
      ]
    },
    "claude-sonnet-bedrock-mantle": {
      "type": "chat",
      "overrideName": "anthropic.claude-sonnet-5",
      "baseUrl": "dial-plugin://model-provider-bedrock",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        { "id": "bedrock-mantle", "extraData": { "region": "us-east-1", "claude_client": "mantle" } }
      ]
    },
    "claude-sonnet-anthropic-api": {
      "type": "chat",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-bedrock",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [{ "id": "anthropic", "key": "<Anthropic API key>" }]
    }
  }
}
```

</details>

**Settings** of the entry (the shared ones are [below](#shared-settings)):

| Setting | Default | Meaning |
|---|---|---|
| `AWS_DEFAULT_REGION` | unset | Region of an upstream with no `extraData.region`. With neither, the call answers `502` |
| `AWS_CLAUDE_DEFAULT_CLIENT` | `legacy` | `legacy` (invoke-model) or `mantle`, anything else stops the start; `extraData.claude_client` wins |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_ASSUME_ROLE_ARN` | unset | Credentials of an upstream whose `extraData` has none. Keep them in DIAL Core's environment |
| `AWS_PROFILE` | unset | Profile of the AWS shared config, when `extraData` has no credentials |
| `AWS_ENDPOINT_URL_STS`, `AWS_ENDPOINT_URL` | unset | STS endpoint for assuming roles |
| `AWS_SESSION_TAGS` | unset | Object: tag key to `Bedrock.modelId` or `UserInfo.<path>`. Tags the session of an assumed role |
| `ANTHROPIC_BEDROCK_BASE_URL`, `ANTHROPIC_BEDROCK_MANTLE_BASE_URL` | per region | **Override** the base URLs of invoke-model and Mantle |
| `ANTHROPIC_BASE_URL` | `https://api.anthropic.com` | Anthropic API, for an upstream with a `key` |
| `ANTHROPIC_MAX_CONNECTIONS`, `ANTHROPIC_POOL_TIMEOUT` | `1000`, `10` | Upstream calls in flight, and the seconds a call waits for a free slot before `503` (`0`: no wait) |
| `REQUEST_TIMEOUT_SECONDS` | `600` | Wait for response headers and for each body read |

#### Vertex AI

Claude on Google Vertex AI, or on the Anthropic API, through the Messages API (`anthropicMessages`). GPT on Vertex AI
speaks the Responses API and goes through the [`openai` adapter](#gpt-on-vertex-ai).

**Plugin entry**, with the region and project of the upstreams that name none:

<details>
<summary>DIAL Core config: Vertex AI plugin entry (region global, project my-gcp-project)</summary>

```json
{
  "plugins": {
    "model-provider-vertexai": {
      "pluginId": "model-provider",
      "settings": {
        "adapter": "vertexai",
        "GCP_DEFAULT_REGION": "global",
        "GCP_PROJECT_ID": "my-gcp-project"
      }
    }
  }
}
```

</details>

**Upstreams.** The adapter decides by the upstream:

| Upstream | Upstream declaration | Credentials |
|---|---|---|
| Vertex AI | no `key`; `extraData.region` and `extraData.project` | Google Application Default Credentials of DIAL Core's environment: one identity for all upstreams |
| Anthropic API | `key` | The key. The URL is `ANTHROPIC_BASE_URL` |
| Azure AI Foundry | an `anthropicMessages` `endpoint` ending in `/anthropic/v1/messages` | The `key`, else an Azure AD token |

<details>
<summary>DIAL Core config: Claude on Vertex AI, two upstreams (two projects), Google Application Default Credentials</summary>

```json
{
  "models": {
    "claude-sonnet-vertexai": {
      "type": "chat",
      "displayName": "Claude Sonnet (Vertex AI)",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-vertexai",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        { "id": "vertexai-project-a", "extraData": { "region": "global", "project": "my-gcp-project-a" } },
        { "id": "vertexai-project-b", "extraData": { "region": "global", "project": "my-gcp-project-b" } }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: Claude on the Anthropic API through the Vertex AI adapter</summary>

```json
{
  "models": {
    "claude-sonnet-anthropic-api-vertexai": {
      "type": "chat",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-vertexai",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [{ "id": "anthropic", "key": "<Anthropic API key>" }]
    }
  }
}
```

</details>

**Settings** of the entry (the shared ones are [below](#shared-settings)):

| Setting | Default | Meaning |
|---|---|---|
| `GCP_DEFAULT_REGION` | unset | Region of an upstream with no `extraData.region` |
| `GCP_PROJECT_ID` | unset | Project of an upstream with no `extraData.project` |
| `GOOGLE_APPLICATION_CREDENTIALS` | unset | File of the credentials: a service account key, or an AWS workload identity file. Else Google's default lookup (`gcloud`, the metadata server) |
| `GOOGLE_CLOUD_QUOTA_PROJECT` | unset | Quota project of the credentials |
| `GCP_LABELS` | unset | Object: label key to `Vertex.modelId` or `UserInfo.<path>`. Labels the requests to Vertex AI, see [GCP labels](#gcp-labels) |
| `ANTHROPIC_VERTEX_BASE_URL` | per region | **Overrides** the Vertex AI base URL, for Claude and for GPT with the GCP vendor when the URL is built from the region and the project |
| `ANTHROPIC_BASE_URL` | `https://api.anthropic.com` | Anthropic API, for an upstream with a `key` |
| `HTTP_MAX_CONNECTIONS` | `250` | Upstream calls in flight |
| `HTTP_POOL_TIMEOUT` | `10` | Seconds a call waits for a free slot, then `503`. `0`: no limit |

##### GCP labels

`GCP_LABELS` attributes the cost of the requests through [GCP labels](https://docs.cloud.google.com/vertex-ai/generative-ai/docs/multimodal/add-labels-to-api-calls), which reach the Cloud Billing export. It is the Vertex AI counterpart of `AWS_SESSION_TAGS`. Setting it enables the feature.

```json
{"application": "Vertex.modelId", "project": "UserInfo.project", "employee": "UserInfo.userClaims.email"}
```

In the process environment the value is the JSON of the object. Each key is the name of a label, and each value is where its value comes from:

| Value source | Provides |
|---|---|
| `Vertex.modelId` | The `model` of the request body |
| `UserInfo.<path>` | A field of the DIAL `GET /v1/user/info` response (`roles`, `project`, `userClaims`) for the API key of the request, by a dot-separated path with list indices, for example `UserInfo.userClaims.email` or `UserInfo.roles.0`. A string is used as it is, anything else as its JSON. It works as in `AWS_SESSION_TAGS`, and needs `DIAL_URL` in the standalone service |

The labels are fitted to the limits of GCP: the keys and the values are lowercased, the unsupported symbols are replaced with `_` (an `@` with `_at_`, so `Jane.Doe@example.com` becomes `jane_doe_at_example_com`), and they are cut at 63 characters. A label whose key doesn't start with a letter is dropped, clashing keys are disambiguated by numeric suffixes `_1`, `_2`, etc., and only the first 32 labels are sent. Every adjustment is logged by label key.

See the [Google documentation on labels](https://docs.cloud.google.com/vertex-ai/generative-ai/docs/multimodal/add-labels-to-api-calls) for the caveats of using them, such as the limit on the unique values of a key and the advice against personal data in labels.

##### Gemini Decisions API

The [Gemini Decisions API](https://aistudio.google.com/api-reference/decisions) (`geminiDecisions`, `POST /gemini/v1beta/decisions`) is passed through to Vertex AI (the `global` location only, for now) and to the Gemini API platform. It needs a DIAL Core that serves the interface. Vertex AI is an upstream with no endpoint: its URL is built from the region and the project of `extraData`, else of `GCP_DEFAULT_REGION` and `GCP_PROJECT_ID`, and the call is authorized with the Google credentials. The Gemini API platform is an upstream with a `baseUrl` of its own and the `key`, which is sent as `x-goog-api-key` and is required. The API has no context caching: DIAL Core's `autoCachingSupported` is not answered.

<details>
<summary>DIAL Core config: Gemini Decisions on Vertex AI</summary>

```json
{
  "models": {
    "gemini-decision-vertexai": {
      "type": "chat",
      "overrideName": "gemini-decision-2",
      "interfaces": {
        "geminiDecisions": { "base_url": "dial-plugin://model-provider-vertexai" }
      },
      "upstreams": [
        {
          "id": "vertexai",
          "extraData": { "region": "global", "project": "<GCP project>" }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: Gemini Decisions on the Gemini API platform</summary>

```json
{
  "models": {
    "gemini-decision-genai": {
      "type": "chat",
      "overrideName": "gemini-decision-2",
      "interfaces": {
        "geminiDecisions": { "base_url": "dial-plugin://model-provider-vertexai" }
      },
      "upstreams": [
        {
          "id": "genai",
          "baseUrl": "https://generativelanguage.googleapis.com",
          "key": "<Gemini API key>",
          "interfaces": { "geminiDecisions": {} }
        }
      ]
    }
  }
}
```

</details>

#### OpenAI

The OpenAI Responses API (`openaiResponses`), the [Decisions API](#decisions-api) (`openaiDecisions`), the [TypeSafe System One API](#typesafe-system-one-api) (`typesafeSystemOne`), and the Messages API (`anthropicMessages`) of Claude on Azure AI Foundry and on the Anthropic API. GPT on Vertex AI is [here](#gpt-on-vertex-ai) too.

**Plugin entry:**

<details>
<summary>DIAL Core config: OpenAI plugin entry</summary>

```json
{
  "plugins": {
    "model-provider-openai": {
      "pluginId": "model-provider",
      "settings": { "adapter": "openai" }
    }
  }
}
```

</details>

**Upstreams.** The adapter decides by the `endpoint` of the upstream's interface. The Responses one ends in
`/responses`, the Messages one has `/v1/messages` in it:

| API | Upstream | `endpoint` | Credentials |
|---|---|---|---|
| Responses | OpenAI, vLLM, any v1 API | `https://<host>/v1/responses` | The `key` as a bearer token. `api.openai.com`, Alibaba Cloud and the `VLLM_DEPLOYMENTS` need one |
| Responses | Azure OpenAI | `https://<resource>/openai/v1/responses` | The `key`, else an Azure AD token (`DefaultAzureCredential`: environment, managed identity, workload identity, ...) |
| Responses | Azure OpenAI, versioned | `https://<resource>/openai/responses`, or `https://<resource>/openai/deployments/<name>/responses` | As above. The client's call carries the `api-version` query parameter, else `400` |
| Responses | Bedrock Mantle | `https://bedrock-mantle.<region>.api.aws/openai/v1/responses`. `/v1/responses` answers `400` for the GPT models | The `key` as a Bedrock API key, else `AWS_BEARER_TOKEN_BEDROCK`, else the AWS credentials (`secretExtraData`, settings, default chain) |
| Responses | Bedrock Runtime | `https://bedrock-runtime.<region>.amazonaws.com/openai/v1/responses` | As Mantle |
| Responses | Bedrock, built from the `extraData` | With `extraData.vendor`: `aws`, no endpoint, see [GPT on Bedrock](#gpt-on-bedrock) | As Mantle |
| Responses | Alibaba Cloud | `https://<host>/compatible-mode/v1/responses`, with `extraData.vendor`: `alibaba-cloud` | The `key`, required |
| Responses | Vertex AI | With `extraData.vendor`: `gcp`, see [GPT on Vertex AI](#gpt-on-vertex-ai) | The `key` as a bearer token, else the Google Application Default Credentials |
| Messages | Azure AI Foundry | `https://<resource>/anthropic/v1/messages` | The `key`, else an Azure AD token |
| Messages | Anthropic API | `https://api.anthropic.com/v1/messages` | The `key`, required |

`extraData.headers_to_proxy` lists the client's headers to pass on. On Bedrock an empty `key` means the AWS default
chain, whatever the `extraData` says.

<details>
<summary>DIAL Core config: GPT on Azure OpenAI, Responses API, two upstreams, API key</summary>

```json
{
  "models": {
    "gpt-5-responses": {
      "type": "chat",
      "displayName": "GPT-5 (Azure OpenAI)",
      "overrideName": "gpt-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "azure-sweden",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://contoso-sweden.openai.azure.com/openai/v1/responses" }
          },
          "key": "<Azure OpenAI API key>"
        },
        {
          "id": "azure-east",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://contoso-east.openai.azure.com/openai/v1/responses" }
          },
          "key": "<Azure OpenAI API key>"
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: GPT on Azure OpenAI, Responses API, no key (Azure AD token)</summary>

```json
{
  "models": {
    "gpt-5-responses-azure-ad": {
      "type": "chat",
      "overrideName": "gpt-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "azure",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://contoso.openai.azure.com/openai/v1/responses" }
          }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: GPT on OpenAI and Qwen on Alibaba Cloud, Responses API, API key</summary>

```json
{
  "models": {
    "gpt-5-responses-openai": {
      "type": "chat",
      "overrideName": "gpt-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "openai",
          "interfaces": { "openaiResponses": { "endpoint": "https://api.openai.com/v1/responses" } },
          "key": "<OpenAI API key>"
        }
      ]
    },
    "qwen-responses-alibaba": {
      "type": "chat",
      "overrideName": "qwen3-max",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "alibaba",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/responses" }
          },
          "extraData": { "vendor": "alibaba-cloud" },
          "key": "<Alibaba Cloud API key>"
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: GPT on Bedrock Mantle, Responses API, AWS credentials of the environment</summary>

```json
{
  "models": {
    "gpt-5-responses-bedrock": {
      "type": "chat",
      "overrideName": "openai.gpt-5.4",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "bedrock-mantle",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://bedrock-mantle.us-east-1.api.aws/openai/v1/responses" }
          }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: Claude on Azure AI Foundry and on the Anthropic API, Messages API, API key</summary>

```json
{
  "models": {
    "claude-sonnet-foundry": {
      "type": "chat",
      "displayName": "Claude Sonnet (Azure AI Foundry)",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "azure",
          "interfaces": {
            "anthropicMessages": { "endpoint": "https://contoso.services.ai.azure.com/anthropic/v1/messages" }
          },
          "key": "<Azure AI Foundry API key>"
        }
      ]
    },
    "claude-sonnet-anthropic-api-openai": {
      "type": "chat",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "anthropic",
          "interfaces": { "anthropicMessages": { "endpoint": "https://api.anthropic.com/v1/messages" } },
          "key": "<Anthropic API key>"
        }
      ]
    }
  }
}
```

</details>

A model whose upstream speaks only the Responses API can serve the Messages API too, and one whose upstream speaks only
the Messages API can serve the Responses API: see [translators](#translators).

##### GPT on Bedrock

GPT on Bedrock serves the Responses API through Bedrock Runtime or Bedrock Mantle. Either the upstream's `endpoint` is
the Bedrock URL (see the table above), or `extraData.vendor`: `aws` makes the adapter build it and the upstream has no
endpoint. An `endpoint` wins over the vendor. The credentials are the same as for the URL-based Bedrock upstreams.
`AWS_BEDROCK_BASE_URL` overrides the URL of a Mantle upstream either way.

| `extraData` | Setting | Default | Values |
|---|---|---|---|
| `region` | `AWS_DEFAULT_REGION` | none: the call answers `500` | An AWS region |
| `endpoint` | `AWS_DEFAULT_ENDPOINT` | `bedrock-runtime` | `bedrock-runtime`, `bedrock-mantle` |

A `region` that is no AWS region, or an `endpoint` that is neither of the two, answers `502`; a setting that is wrong
answers `500`. The URL is `https://bedrock-runtime.<region>.amazonaws.com/openai/v1/responses` for `bedrock-runtime`,
and the Mantle one of the table above for `bedrock-mantle`. The two take different model names (`overrideName`):
`bedrock-runtime` an inference profile (`us.openai.gpt-5.5`, `global.openai.gpt-5.5`), `bedrock-mantle` the base model
(`openai.gpt-5.5`).

<details>
<summary>DIAL Core config: GPT on Bedrock Mantle, Responses API + Messages API (translated by the plugin), region and endpoint in the extra data</summary>

```json
{
  "models": {
    "gpt-bedrock": {
      "type": "chat",
      "displayName": "GPT (Bedrock Mantle)",
      "overrideName": "openai.gpt-5.5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {},
        "anthropicMessages": {}
      },
      "upstreams": [
        { "id": "bedrock", "extraData": { "vendor": "aws", "region": "us-east-1", "endpoint": "bedrock-mantle" } }
      ]
    }
  }
}
```

</details>

With no endpoint the plugin translates a Messages request too, as the URL it builds is that of the Responses API.

##### GPT on Vertex AI

GPT on Google Vertex AI serves the Responses API at `.../publishers/openai/v1/responses`. It goes through this `openai`
adapter, not the `vertexai` one, which is for Claude. `extraData.vendor`: `gcp` marks the upstream. Without a `key` the
call is authorized with the Google Application Default Credentials of DIAL Core's environment, as the
[Vertex AI](#vertex-ai) adapter's are (`GOOGLE_APPLICATION_CREDENTIALS` and the other settings of that section apply);
a `key` is sent as the bearer token instead. The model name (`overrideName`) is the bare one, with no `openai/`. The
model has to be enabled in the project first (Model Garden).

The upstream says where GPT is in one of three ways. Create, retrieve, delete, cancel and `input_tokens` all follow from
it:

| Way | The upstream has | URL |
|---|---|---|
| 1. Region and project | `extraData`: `vendor`, `region` (else `GCP_DEFAULT_REGION`), `project` (else `GCP_PROJECT_ID`). No endpoint | Built, see below |
| 2. Endpoint, for a gateway or a debug | `interfaces.openaiResponses.endpoint`: the whole URL, ending in `/responses`. `extraData.vendor` | As given |
| 3. Base URL, preferred to 2 | `baseUrl` ending in `/publishers/openai` and `interfaces.openaiResponses: {}`. `extraData.vendor` | DIAL Core adds `/v1/responses` |

The URL of way 1, where the host is `aiplatform.googleapis.com` for the region `global`, `aiplatform.<region>.rep.googleapis.com` for the multi-regions `us` and `eu`, and `<region>-aiplatform.googleapis.com` for any other one (`us-central1`, `europe-west4`, ...):

```
https://<host>/v1/projects/<project>/locations/<region>/publishers/openai/v1/responses
```

A region or a project with no value anywhere answers `500`, and the message says which of the two is missing.

<details>
<summary>DIAL Core config: GPT on Vertex AI, Responses API, region and project (way 1), Google Application Default Credentials</summary>

```json
{
  "models": {
    "gpt-vertexai": {
      "type": "chat",
      "displayName": "GPT (Vertex AI)",
      "overrideName": "gpt-6.3-astra",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        { "id": "vertexai", "extraData": { "vendor": "gcp", "region": "global", "project": "my-gcp-project" } }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: GPT on Vertex AI, Responses API, base URL (way 3), Google Application Default Credentials</summary>

```json
{
  "models": {
    "gpt-vertexai": {
      "type": "chat",
      "displayName": "GPT (Vertex AI)",
      "overrideName": "gpt-6.3-astra",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "vertexai",
          "baseUrl": "https://aiplatform.googleapis.com/v1/projects/my-gcp-project/locations/global/publishers/openai",
          "interfaces": { "openaiResponses": {} },
          "extraData": { "vendor": "gcp" }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: GPT on Vertex AI, Responses API + Messages API (translated by the plugin), endpoint (way 2)</summary>

```json
{
  "models": {
    "gpt-vertexai": {
      "type": "chat",
      "displayName": "GPT (Vertex AI)",
      "overrideName": "gpt-6.3-astra",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {},
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "vertexai",
          "interfaces": {
            "openaiResponses": {
              "endpoint": "https://aiplatform.googleapis.com/v1/projects/my-gcp-project/locations/global/publishers/openai/v1/responses"
            },
            "anthropicMessages": {
              "endpoint": "https://aiplatform.googleapis.com/v1/projects/my-gcp-project/locations/global/publishers/openai/v1/responses"
            }
          },
          "extraData": { "vendor": "gcp" }
        }
      ]
    }
  }
}
```

</details>

The Messages API is [translated](#auto-translation) when the `anthropicMessages` interface has the Responses URL as its
`endpoint`, as in the last config. With way 1 (the GCP vendor and no endpoint) the plugin translates a Messages request too, as the URL it builds is that of the Responses API.

**Settings** of the entry (the shared ones are [below](#shared-settings)):

| Setting | Default | Meaning |
|---|---|---|
| `HTTP_MAX_CONNECTIONS` | `1000` | Upstream calls in flight |
| `HTTP_POOL_TIMEOUT` | `10` | Seconds a call waits for a free slot, then `503`. `0`: no limit |
| `SSE_HEARTBEAT_INTERVAL` | `0` (off) | Seconds of silence in a Responses stream before a `: ping` |
| `AZURE_OPEN_AI_SCOPE` | `https://cognitiveservices.azure.com/.default` | Scope of the Azure AD token |
| `AWS_BEDROCK_BASE_URL` | unset | **Overrides** the base URL of every Bedrock Mantle upstream, whether its `endpoint` or the [`aws` vendor](#gpt-on-bedrock) gives the URL. The region and the credentials still come from the upstream. Not for Runtime |
| `AWS_DEFAULT_REGION` | unset | Region of a [GPT on Bedrock](#gpt-on-bedrock) upstream with no `extraData.region`. With neither, the call answers `500` |
| `AWS_DEFAULT_ENDPOINT` | `bedrock-runtime` | `bedrock-runtime` or `bedrock-mantle`: the Bedrock endpoint of a [GPT on Bedrock](#gpt-on-bedrock) upstream with no `extraData.endpoint` |
| `AWS_BEARER_TOKEN_BEDROCK` | unset | Bedrock bearer token, for an upstream with no `key` |
| `VLLM_DEPLOYMENTS`, `QWEN3_ASR_VLLM_DEPLOYMENTS` | unset | Comma-separated models that need a `key`, else `401` |
| `GCP_DEFAULT_REGION`, `GCP_PROJECT_ID`, `GOOGLE_APPLICATION_CREDENTIALS`, `GOOGLE_CLOUD_QUOTA_PROJECT` | unset | Region, project and credentials of a [GPT on Vertex AI](#gpt-on-vertex-ai) upstream, as in the [Vertex AI](#vertex-ai) section |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_ASSUME_ROLE_ARN` | unset | AWS credentials of a Bedrock upstream whose `extraData` has none, like the [Bedrock](#bedrock) ones |

##### Decisions API

The [OpenAI Decisions API](https://developers.openai.com/api/docs/guides/decisions) (`openaiDecisions`, `POST /openai/v1/decisions`) is passed through to OpenAI and to Azure OpenAI (the v1 API only). It needs a DIAL Core that serves the interface. A platform upstream requires the `key`, an Azure one falls back to an Azure AD token without it. Automatic prompt caching works when the interface has `"autoCachingSupported": true`.

<details>
<summary>DIAL Core config: Decisions API on Azure OpenAI</summary>

```json
{
  "models": {
    "gpt-6-luna-decisions": {
      "type": "chat",
      "overrideName": "gpt-6-luna",
      "interfaces": {
        "openaiDecisions": {
          "base_url": "dial-plugin://model-provider-openai",
          "features": { "autoCachingSupported": true }
        }
      },
      "upstreams": [
        {
          "id": "azure",
          "baseUrl": "https://contoso.openai.azure.com/openai",
          "key": "<Azure OpenAI API key>",
          "interfaces": { "openaiDecisions": {} }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: Decisions API on the OpenAI platform</summary>

```json
{
  "models": {
    "gpt-6-luna-decisions-platform": {
      "type": "chat",
      "overrideName": "gpt-6-luna",
      "interfaces": {
        "openaiDecisions": {
          "base_url": "dial-plugin://model-provider-openai",
          "features": { "autoCachingSupported": true }
        }
      },
      "upstreams": [
        {
          "id": "openai",
          "baseUrl": "https://api.openai.com",
          "key": "<OpenAI API key>",
          "interfaces": { "openaiDecisions": {} }
        }
      ]
    }
  }
}
```

</details>

##### TypeSafe System One API

The [TypeSafe System One API](https://docs.typesafe.ai/api/system-one) (`typesafeSystemOne`, `POST /typesafe/v1/systemone`, Jev) is passed through to TypeSafe's platform, to Databricks (`.../ai-gateway/typesafe`) and to Microsoft Foundry (`.../providers/microsoft`). It needs a DIAL Core that serves the interface. A platform upstream requires the `key` as a bearer token. A Foundry one takes it as an `api-key` and falls back to an Azure AD token without it. TypeSafe's opt-in headers (`TypeSafe-Danger-Zone-Images`) go upstream when `extraData.headers_to_proxy` lists them. No caching.

<details>
<summary>DIAL Core config: System One on Microsoft Foundry</summary>

```json
{
  "models": {
    "jev-foundry": {
      "type": "chat",
      "overrideName": "decision-1.1",
      "interfaces": {
        "typesafeSystemOne": { "base_url": "dial-plugin://model-provider-openai" }
      },
      "upstreams": [
        {
          "id": "foundry",
          "baseUrl": "https://contoso.services.ai.azure.com/providers/microsoft",
          "key": "<Azure API key>",
          "interfaces": { "typesafeSystemOne": {} }
        }
      ]
    }
  }
}
```

</details>

<details>
<summary>DIAL Core config: System One on the TypeSafe platform</summary>

```json
{
  "models": {
    "jev": {
      "type": "chat",
      "overrideName": "jev-latest",
      "interfaces": {
        "typesafeSystemOne": { "base_url": "dial-plugin://model-provider-openai" }
      },
      "upstreams": [
        {
          "id": "typesafe",
          "baseUrl": "https://api.typesafe.ai",
          "key": "<TypeSafe API key>",
          "interfaces": { "typesafeSystemOne": {} }
        }
      ]
    }
  }
}
```

</details>

#### Shared settings

Every entry takes these, with the `adapter`:

| Setting | Default | Meaning |
|---|---|---|
| `http_proxy`, `https_proxy`, `no_proxy` | unset | Proxy for upstream calls. In the process environment, the upper-case name is read when the lower-case one is not set |
| `DIAL_URL` | unset | DIAL Core URL of the standalone service, for the user info of the `UserInfo.*` session tags and GCP labels. The plugin calls DIAL Core through its host and does not read it |

How settings are read:

- A setting either defaults or overrides. The `*_DEFAULT_*` settings and `GCP_PROJECT_ID` **default**: they fill in what
  the model's `extraData` leaves out, and the `extraData` wins. The `*_BASE_URL` settings **override**: set, they replace
  the URL the adapter would call, for every model of the entry, whatever the `endpoint` or the `extraData` say.
  `AWS_BEDROCK_BASE_URL` replaces the URL of every Bedrock Mantle upstream of the `openai` adapter, an upstream that
  names Mantle in its `endpoint` as well as one the `aws` vendor builds it for; which region signs the call, and with
  which credentials, still comes from the upstream.
- Only the names of the tables are accepted. A value is an integer (the connection, timeout and heartbeat settings), an
  object of strings (`AWS_SESSION_TAGS`, `GCP_LABELS`) or a string (the rest). `null` is the same as leaving the setting out.
- A setting left out of the entry comes from DIAL Core's environment. **Keep credentials there**: DIAL Core returns
  settings as written through its API. The cloud SDKs also read their own variables from it: the AWS default chain
  (`AWS_PROFILE`, web identity, instance credentials), Azure's `DefaultAzureCredential` and Google's application default
  credentials.
- DIAL Core checks the settings against the JSON Schema of the plugin, which it lists at
  `GET /v1/admin/plugin-providers`.
- Settings apply from the next request, with no restart.

### Translators

An entry of the `translator` plugin converts the requests of a DIAL Core translator to another API and calls DIAL Core
back, in its own process, for the deployment's own API. Its `direction` setting says which translation it does.

#### Anthropic Messages API to OpenAI Responses API

A model whose upstream speaks only the OpenAI Responses API (Azure OpenAI, Bedrock Mantle, ...) can be called with the
Anthropic Messages API, so that a client such as Claude Code works with it. The request, the answer and the stream are
translated. What is translated, what is dropped (thinking blocks of another model's signature, `cache_control`,
`blocked_domains` and more), and every failure are in
[docs/messages-to-responses-translation.md](docs/messages-to-responses-translation.md).

##### Auto translation

There is nothing to declare. The `openai` adapter looks at the `endpoint` of the upstream's `anthropicMessages`
interface on each Messages request: one ending in `/responses` is translated, one with `/v1/messages` in it is passed
through. So a Responses deployment serves the Messages API as well, once its `anthropicMessages` interface points at
the `openai` entry and the upstream gives it the Responses URL:

<details>
<summary>DIAL Core config: GPT on Azure OpenAI, Responses API + Messages API (translated by the plugin), API key</summary>

```json
{
  "models": {
    "gpt-5": {
      "type": "chat",
      "displayName": "GPT-5 (Azure OpenAI)",
      "overrideName": "gpt-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "openaiResponses": {},
        "anthropicMessages": {}
      },
      "upstreams": [
        {
          "id": "azure",
          "interfaces": {
            "openaiResponses": { "endpoint": "https://contoso.openai.azure.com/openai/v1/responses" },
            "anthropicMessages": { "endpoint": "https://contoso.openai.azure.com/openai/v1/responses" }
          },
          "key": "<Azure OpenAI API key>"
        }
      ]
    }
  }
}
```

</details>

##### Manual translation

DIAL Core's own _translator_ contract: the model's Messages interface is a translator, and the Responses call goes to
DIAL Core itself (the model is the deployment `out`). Three pieces:

1. The plugin entry, with the `direction` `anthropicMessagesToOpenaiResponses`:

   <details>
   <summary>DIAL Core config: translator plugin entry (Messages API to Responses API)</summary>

   ```json
   {
     "plugins": {
       "anthropic-to-responses": {
         "pluginId": "translator",
         "settings": { "direction": "anthropicMessagesToOpenaiResponses" }
       }
     }
   }
   ```

   </details>

2. The [DIAL Core translator](https://github.com/epam/ai-dial-core/blob/development/docs/dynamic-settings/translators.md),
   whose `baseUrl` names the plugin entry:

   <details>
   <summary>DIAL Core config: translator (Messages API to Responses API) served by the plugin</summary>

   ```json
   {
     "translators": {
       "anthropicMessagesToOpenaiResponses": {
         "in": "anthropicMessages",
         "out": "openaiResponses",
         "baseUrl": "dial-plugin://anthropic-to-responses"
       }
     }
   }
   ```

   </details>

3. The model: its `anthropicMessages` interface is in `translator` mode and names the translator. The model serves the
   Responses API itself, pass-through (that is what the translator calls back), so the upstream lists only
   `openaiResponses`. `translator` is the translator's name as a string: an object there is read as an inline
   definition (`in`, `out`, `baseUrl`), not as a reference:

   <details>
   <summary>DIAL Core config: GPT on Azure OpenAI, Responses API + Messages API (DIAL Core translator), API key</summary>

   ```json
   {
     "models": {
       "gpt-5-translator": {
         "type": "chat",
         "displayName": "GPT-5 (Azure OpenAI)",
         "overrideName": "gpt-5",
         "baseUrl": "dial-plugin://model-provider-openai",
         "interfaces": {
           "openaiResponses": {},
           "anthropicMessages": {
             "mode": "translator",
             "translator": "anthropicMessagesToOpenaiResponses"
           }
         },
         "upstreams": [
           {
             "id": "azure",
             "interfaces": {
               "openaiResponses": { "endpoint": "https://contoso.openai.azure.com/openai/v1/responses" }
             },
             "key": "<Azure OpenAI API key>"
           }
         ]
       }
     }
   }
   ```

   </details>

The standalone service serves the same at `POST /openaiResponses/anthropic/v1/messages`, as a translator whose `baseUrl`
is `<this service>/openaiResponses`; it calls `<DIAL_URL>openai/v1/responses` with the caller's key.

#### OpenAI Responses API to Anthropic Messages API

The other way round: a model whose upstream speaks only the Anthropic Messages API (Claude on Azure AI Foundry or on the
Anthropic API) can be called with the OpenAI Responses API, so that a client such as Codex or the OpenAI SDKs works with
it. The request, the answer and the stream are translated. Nothing is stored: a response cannot be retrieved or
continued (`previous_response_id`). Only function tools and the web search are translated, the other tools of the
Responses API are a `400`. What is translated, how thinking is carried between turns, and every failure are in
[docs/responses-to-messages-translation.md](docs/responses-to-messages-translation.md).

##### Auto translation

There is nothing to declare. The `openai` adapter looks at the `endpoint` of the upstream's `openaiResponses`
interface on each Responses request: one with `/v1/messages` in it is translated, one ending in `/responses` is passed
through. The `vertexai` and `bedrock` adapters, whose upstream always speaks the Messages API, translate every
Responses request. So a Messages deployment serves the Responses API as well, once its `openaiResponses` interface
points at the `openai` entry and the upstream gives it the Messages URL:

<details>
<summary>DIAL Core config: Claude on Azure AI Foundry, Messages API + Responses API (translated by the plugin), API key</summary>

```json
{
  "models": {
    "claude-sonnet-foundry": {
      "type": "chat",
      "displayName": "Claude Sonnet (Azure AI Foundry)",
      "overrideName": "claude-sonnet-5-5",
      "baseUrl": "dial-plugin://model-provider-openai",
      "interfaces": {
        "anthropicMessages": {},
        "openaiResponses": {}
      },
      "upstreams": [
        {
          "id": "foundry",
          "interfaces": {
            "anthropicMessages": { "endpoint": "https://contoso.services.ai.azure.com/anthropic/v1/messages" },
            "openaiResponses": { "endpoint": "https://contoso.services.ai.azure.com/anthropic/v1/messages" }
          },
          "key": "<Azure AI Foundry API key>"
        }
      ]
    }
  }
}
```

</details>

##### Manual translation

DIAL Core's own _translator_ contract: the model's Responses interface is a translator, and the Messages call goes to
DIAL Core itself (the model is the deployment `out`). The pieces are those of the
[Messages translation](#manual-translation), with the `direction` `openaiResponsesToAnthropicMessages` and one more
setting, **`MAX_OUTPUT_TOKENS`, required**: the `max_tokens` of a request that sets no `max_output_tokens` (Anthropic
requires one).

<details>
<summary>DIAL Core config: translator plugin entry and translator (Responses API to Messages API)</summary>

```json
{
  "plugins": {
    "responses-to-anthropic": {
      "pluginId": "translator",
      "settings": { "direction": "openaiResponsesToAnthropicMessages", "MAX_OUTPUT_TOKENS": 32000 }
    }
  },
  "translators": {
    "openaiResponsesToAnthropicMessages": {
      "in": "openaiResponses",
      "out": "anthropicMessages",
      "baseUrl": "dial-plugin://responses-to-anthropic"
    }
  }
}
```

</details>

The model's `openaiResponses` interface is `{ "mode": "translator", "translator": "openaiResponsesToAnthropicMessages" }`,
beside its pass-through `anthropicMessages` interface.

The standalone service serves the same at `POST /anthropicMessages/openai/v1/responses`, as a translator whose `baseUrl`
is `<this service>/anthropicMessages`; it calls `<DIAL_URL>anthropic/v1/messages` with the caller's key, and has no
default for `max_output_tokens`.

## Deployment

Needs a DIAL Core version with the
[plugin API](https://github.com/epam/ai-dial-core/blob/development/docs/dynamic-settings/plugins.md).

### Image

The plugin is published as an image with the jar only:
[`epam/ai-dial-model-provider-plugin`](https://hub.docker.com/r/epam/ai-dial-model-provider-plugin). Its jar lives in a
plugin directory of DIAL Core's image, `/app/plugins/<group>/<plugin>/`:

```dockerfile
FROM epam/ai-dial-model-provider-plugin:<version> AS model-provider-plugin

FROM epam/ai-dial-core:<DIAL Core version>
COPY --from=model-provider-plugin / /app/plugins/custom/model-provider/
```

On Kubernetes 1.35+ the image can be mounted as a volume instead
([dial-core Helm chart](https://github.com/epam/ai-dial-helm/blob/main/charts/dial-core/README.md)):

```yaml
core:
  extraVolumes:
    - name: plugin-model-provider
      image:
        reference: epam/ai-dial-model-provider-plugin:<version>
        pullPolicy: IfNotPresent
  extraVolumeMounts:
    - name: plugin-model-provider
      mountPath: /app/plugins/custom/model-provider
      readOnly: true
```

- One copy of the jar stays in the directory: a new version replaces it, and two copies stop DIAL Core.
- A jar is never directly in `/app/plugins` or `/app/plugins/custom`, and nothing is mounted over `/app/plugins`.
- A plugin jar is built for one DIAL Core version. A new jar takes a restart.

### Plugin entries

- There is one `model-provider` entry per adapter in use (more, when the settings differ), and one `translator` entry
  per direction.
- A plugin URL, `dial-plugin://<entry name>`, names an entry.
- The settings are those of the [model provider](#model-providers) tables, and are checked when the config is read. How
  they are read is under [Shared settings](#shared-settings).

### Models

- An interface of a model is served by the plugin when its `base_url` (or the model's `baseUrl`, for an interface with none) is a plugin
  URL, and by a translator when its `mode` is `translator`.
- A plugin URL works only in the platform config. A URL of a missing entry answers `502`.
- The model's `upstreams` stay as they are. The adapter decides which it accepts.
- To roll back, the HTTP base URL goes back in place of the plugin URL.

## Limitations

- Only the Messages, Responses, Decisions, System One and Gemini Decisions APIs, each on its own plugins. Other routes (chat completions, embeddings and so on) answer `404`.
- Responses, Decisions, System One and Gemini Decisions requests are proxied as they are. DIAL file URLs are not downloaded or inlined.
- A missing or wrong upstream setting (endpoint, key) answers `502`.
- Upstream calls are not retried. Redirects are not followed.
- The Messages API for a Responses model: `count_tokens` is `404`; `cache_control` is ignored (no `prompt_cache_key` is
  sent: only DIAL Core's cache affinity headers are carried over); `stop_sequences` and a few more parameters
  are dropped; a web search's `blocked_domains` is dropped, so the search is not restricted; a `thinking` block that
  this plugin did not sign (another model's, or without its signature) is dropped with its text. See the
  [translation docs](docs/messages-to-responses-translation.md).
- The Responses API for a Messages model: nothing is stored (no `previous_response_id`, no retrieval); only function
  tools and the web search are translated (any other tool is a `400`); a `reasoning` item that this plugin did not wrap
  is dropped with its summary; prompt caching is always requested. See the
  [translation docs](docs/responses-to-messages-translation.md).

## Development

Needs JDK 25 and Python 3.10+ (for the HTTP test cases in [`http-tests`](http-tests/README.md)).

The `plugin` module compiles against DIAL Core's plugin API from GitHub Packages, which asks for a token even for a
public package. Set it before any build:

```sh
export GPR_USERNAME=<github user>
export GPR_PASSWORD=<token with the read:packages scope>
```

```sh
make lint test           # Checkstyle, PMD, formatting check, tests
make format              # format the sources
make install_git_hooks   # pre-push formatting check
make build-plugin-jar    # plugin/build/plugins/aidial-model-provider-plugin-<version>.jar
make bump-ai-dial-plugin-api PACKAGE_VERSION=0.51.0   # build against another plugin API version
make serve               # run the standalone service
docker build -f plugin/Dockerfile --secret id=GPR_USERNAME --secret id=GPR_PASSWORD -t model-provider-plugin .
```

Tests against live clouds: [`integration-tests`](integration-tests/README.md).

CI runs `make lint test`, then builds the plugin image and publishes it to Docker Hub.

### Standalone service

The same code can also run as a separate service next to DIAL Core. It is optional.

```sh
docker build -t ai-dial-model-provider .
docker run --rm -p 5000:5000 --env-file .env ai-dial-model-provider
```

Set the model's `baseUrl` (or the interface's `base_url`) to `http://<host>:5000/compat/<adapter>`. Plugin and service answer the same requests
the same way, so a model moves between them by changing the base URL only:

| Plugin | Service |
|---|---|
| `dial-plugin://model-provider-bedrock` | `http://model-provider:5000/compat/bedrock` |

Paths served. Everything else answers `404 {"detail":"Not Found"}`:

| Path | Served |
|---|---|
| `POST /compat/{openai,vertexai,bedrock}/anthropic/v1/messages` | Messages API, streamed or whole |
| `POST /compat/{openai,vertexai,bedrock}/anthropic/v1/messages/count_tokens` | Token counts (`404` on Bedrock invoke-model) |
| `POST /compat/openai/openai/v1/responses` | Responses API: create, streamed or whole |
| `POST /compat/openai/openai/v1/decisions` | Decisions API |
| `POST /compat/openai/typesafe/v1/systemone` | TypeSafe System One API |
| `POST /compat/vertexai/gemini/v1beta/decisions` | Gemini Decisions API |
| `POST /compat/{vertexai,bedrock}/openai/v1/responses` | Responses API over their Messages API |
| `POST /openaiResponses/anthropic/v1/messages` | Messages API over DIAL Core's Responses API |
| `POST /anthropicMessages/openai/v1/responses` | Responses API over DIAL Core's Messages API |
| `POST …/responses/input_tokens` | Input token count |
| `GET`, `DELETE …/responses/{id}`, `POST …/responses/{id}/cancel` | Retrieve, delete, cancel |
| `GET /health` | Health check |

The service reads the same variables as the plugin's settings, from its environment, and `DIAL_URL`: it fetches the user
info for `UserInfo.*` session tags and GCP labels there, and calls back the translator, so it is required for them. More variables:

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `5000` | Listening port |
| `LOG_LEVEL` | `INFO` | Log level |
| `OTEL_TRACES_EXPORTER` | unset | Tracing is off unless set (`otlp`, `console`). Other `OTEL_*` variables go to the OpenTelemetry SDK. Traces only. The plugin has no such setting: its upstream calls are spans of DIAL Core's trace |
| `USE_SYSTEM_CA_CERTS` | unset | Import `/certificates/*.crt` at start |
| `JAVA_OPTS` | unset | JVM flags, for example `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` |
