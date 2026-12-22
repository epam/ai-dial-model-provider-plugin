# Integration tests against the clouds

Live tests of the service against AWS Bedrock, Google Vertex AI and Azure, with real credentials and real models. They
are not part of `make test` or `make lint` (`make lint` still compiles and lints them: Checkstyle, PMD, Spotless).

```sh
make integration-tests-smoke   # who am I on each cloud, and does each model answer? a table with the reasons
make integration-tests         # the tests; ARGS="--tests '*AwsIntegrationTest'" runs one cloud
```

Run the smoke report first. It checks the login of each cloud with its command line tool (`aws sts`, `gcloud`, `az`),
puts one question to every model of the catalog through the service, and names the problem of each one that does not
answer: not logged in (`401`), no permission or a firewall (`403`), a model that is not there for the account, region or
project (`404`, `400`), a quota (`429`). It exits with 1 when anything is not OK.

## What is tested

Every model of `Catalog`, through the API of the cloud, as DIAL Core would call it:

| Cloud | API | Models | Ways |
| ----- | --- | ------ | ---- |
| AWS | Anthropic Messages | Claude | invoke-model (`legacy`) and `mantle` clients, the AWS profile |
| AWS | OpenAI Responses, translated | Claude | invoke-model (`legacy`) and `mantle` clients, the AWS profile: the service translates the request to the Messages API |
| AWS | OpenAI Responses | GPT | Bedrock Mantle, the AWS profile; and the AWS vendor: the URL from the region and the endpoint |
| AWS | Anthropic Messages, translated | GPT | Bedrock Mantle, the AWS profile, and the AWS vendor: the service translates the request to the Responses API |
| GCP | Anthropic Messages | Claude | Vertex AI (global endpoint), Application Default Credentials |
| GCP | OpenAI Responses | GPT | Vertex AI (global endpoint), the GCP vendor: the URL from the region and the project, Application Default Credentials |
| GCP | Anthropic Messages, translated | GPT | Vertex AI, as above: translated to the Responses API |
| GCP | OpenAI Responses, translated | Claude | Vertex AI (global endpoint), Application Default Credentials: translated to the Messages API |
| Azure | Anthropic Messages | Claude | AI Foundry, by API key and by `DefaultAzureCredential` |
| Azure | OpenAI Responses | GPT | Azure OpenAI, by API key and by `DefaultAzureCredential` |
| Azure | Anthropic Messages, translated | GPT | Azure OpenAI, by API key and by `DefaultAzureCredential`: translated to the Responses API |
| Azure | OpenAI Responses, translated | Claude | AI Foundry, by API key and by `DefaultAzureCredential`: translated to the Messages API |
| Azure | OpenAI Decisions | GPT | Azure OpenAI, by API key and by `DefaultAzureCredential`, in `DecisionsIntegrationTest` |
| Azure | TypeSafe System One | Microsoft-Decision-1.1 | Microsoft Foundry, by API key and by `DefaultAzureCredential`, in `SystemOneIntegrationTest`; needs a deployment of the model named `decision-1.1` in the resource (a name may not have "Microsoft" in it) |
| GCP | Gemini Decisions | Gemini Decision 2 | Vertex AI (global endpoint), Application Default Credentials; the Gemini API platform too with `GEMINI_API_KEY` set, in `GeminiDecisionsIntegrationTest` |
| TypeSafe | TypeSafe System One | Jev | `api.typesafe.ai`, with `TYPESAFE_API_KEY` set (the tests of it are left out without one) |

GPT on Vertex AI needs the model enabled in the project (`gpt-6.3-astra`, see the README of the repository). On a developer machine `DefaultAzureCredential` falls back to the credentials of `az login`.

Two tests for each, in `CloudIntegrationTest`, run by one class per cloud:

1. `answersSimpleQuestion`: "What is 2+3?", the answer contains `5`.
2. `callsTool`: "What's the weather?" with a `get_weather` tool, the model calls it. The newer models refuse a forced
   tool choice, and ask "which city?" of a tool that takes one, so the tool takes no argument and the request says to
   call tools at once.

The Decisions API has its own class, `DecisionsIntegrationTest`, and its models are in `Catalog.decisions`: they answer with typed answers, not text, and offer no tools. It asks a simple question, one question of each kind (predicate, choice, score), a stream (refused), and a long input twice (the cache: the first call writes the prefix and the plugin stamps the cache headers DIAL Core asked for, the second reads it).

The service runs in the test JVM (`Service`), on the same code and settings as the standalone process, so the cloud SDKs
find their credentials the way they do there. The tests send plain HTTP to it.

## Setup

| What | Where |
| ---- | ----- |
| AWS profile and region, GCP project | `.env` in the repository root (git-ignored, see `.env.example`); the environment wins |
| Azure resource and API key | `integration-tests/azure.local.json` (git-ignored, see `azure.example.json`) |
| Logins | `aws sso login --profile <AWS_PROFILE>`, `gcloud auth application-default login`, `az login` |

The Azure resource must accept calls from your machine: a resource with a network firewall answers `403 Access denied
due to Virtual Network/Firewall rules` to every key and token alike (the smoke report shows it).

## Adding a model

Add its id to the list of its cloud in `Catalog`. Nothing else: the suites and the smoke report read the catalog.
