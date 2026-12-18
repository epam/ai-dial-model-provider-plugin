package com.epam.aidial.provider.integration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every model under test and every way to reach it, as DIAL Core would send it: the headers that choose the upstream
 * and its credentials. The suites and the smoke report both read it, so a model added here is tested and reported.
 *
 * <p>Claude is reached on Bedrock with both clients (invoke-model, {@code legacy}, and {@code mantle}), on Vertex AI,
 * and on Azure AI Foundry; GPT through the Responses API on Bedrock Mantle and Azure OpenAI, and through the Messages
 * API too, which the service translates to the Responses API of the same upstream. Claude on Azure AI Foundry is also
 * reached through the Responses API, which the service translates to the Messages API of the same upstream. Azure goes
 * twice, by API key and by {@code DefaultAzureCredential}, which on a developer machine falls back to {@code az login}.
 * Claude on Bedrock and on Vertex AI is reached through the Responses API too, which the Bedrock and Vertex AI mounts
 * translate to the Messages API of the same upstream. GPT on Vertex AI goes through the openai mount with the GCP
 * vendor, which builds the URL of the Responses API from the region and the project and authorizes with the
 * Application Default Credentials; the model has to be enabled in the project.
 */
final class Catalog {

    // The model ids of the clouds: a Bedrock inference profile for invoke-model, a bare model id for Mantle.
    private static final List<String> BEDROCK_INVOKE_CLAUDE = List.of(
            "global.anthropic.claude-fable-5-2",
            "global.anthropic.claude-opus-5-5",
            "global.anthropic.claude-sonnet-5-5",
            "global.anthropic.claude-haiku-5-5");
    private static final List<String> BEDROCK_MANTLE_CLAUDE =
            List.of("anthropic.claude-fable-5", "anthropic.claude-opus-5-5", "anthropic.claude-sonnet-5");
    private static final List<String> BEDROCK_MANTLE_GPT =
            List.of("openai.gpt-6.1-sol", "openai.gpt-6-luna", "openai.gpt-5.5", "openai.gpt-5.4");
    // The model that is also reached with no endpoint, which the AWS vendor builds from its region and endpoint.
    private static final String BEDROCK_MANTLE_GPT_VENDOR = "openai.gpt-6-luna";
    // The newest Claude models are served from Vertex AI's global endpoint, not from every region. Not listed: the
    // Fable models, which the project has no quota for (429 on the global endpoint).
    private static final String VERTEX_REGION = "global";
    private static final List<String> VERTEX_CLAUDE =
            List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5");
    private static final List<String> VERTEX_GPT = List.of("gpt-6.3-astra");
    // The names of the deployments of the Azure resource.
    private static final List<String> AZURE_CLAUDE = List.of("claude-sonnet-5-5");
    // The name of the Microsoft-Decision-1.1 deployment of the Azure resource (TypeSafe System One on Microsoft
    // Foundry).
    private static final String GEMINI_DECISION = "gemini-decision-2";
    private static final String GEMINI_DECISIONS_PATH = "/compat/vertexai/gemini/v1beta/decisions";
    private static final String AZURE_SYSTEM_ONE = "decision-1.1";
    private static final List<String> AZURE_GPT = List.of("gpt-6-luna", "gpt-5.4-2026-03-05", "gpt-5.2");

    private Catalog() {}

    static List<Deployment> of(Cloud cloud) {
        return switch (cloud) {
            case AWS -> aws();
            case GCP -> gcp();
            case AZURE -> azure();
            case TYPESAFE -> List.of();
        };
    }

    private static List<Deployment> aws() {
        String region = Env.require("AWS_DEFAULT_REGION");
        var out = new ArrayList<Deployment>();
        BEDROCK_INVOKE_CLAUDE.forEach(model -> claudeOnBedrock(out, "legacy", region, model));
        BEDROCK_MANTLE_CLAUDE.forEach(model -> claudeOnBedrock(out, "mantle", region, model));
        // No key and no extra data: the AWS profile of the settings signs the call.
        String mantle = "https://bedrock-mantle.%s.api.aws/openai/v1/responses".formatted(region);
        Map<String, String> mantleHeaders = Map.of("X-Upstream-Endpoint", mantle);
        BEDROCK_MANTLE_GPT.forEach(model -> {
            out.add(responses(Cloud.AWS, "mantle", "openai", model, mantleHeaders));
            out.add(messagesOverResponses(Cloud.AWS, "mantle", model, mantleHeaders));
        });
        String vendorExtra = """
                {"vendor": "aws", "region": "%s", "endpoint": "bedrock-mantle"}"""
                .formatted(region);
        Map<String, String> vendorHeaders = Map.of("X-Upstream-Extra-Data", vendorExtra);
        out.add(responses(Cloud.AWS, "mantle-vendor", "openai", BEDROCK_MANTLE_GPT_VENDOR, vendorHeaders));
        out.add(messagesOverResponses(Cloud.AWS, "mantle-vendor", BEDROCK_MANTLE_GPT_VENDOR, vendorHeaders));
        return out;
    }

    private static void claudeOnBedrock(List<Deployment> out, String client, String region, String model) {
        String extra = """
                {"region": "%s", "claude_client": "%s"}""".formatted(region, client);
        Map<String, String> headers = Map.of("X-Upstream-Extra-Data", extra);
        out.add(messages(Cloud.AWS, client, "bedrock", model, headers));
        out.add(responsesOverMessages(Cloud.AWS, client, "bedrock", model, headers));
    }

    private static List<Deployment> gcp() {
        String extra = """
                {"region": "%s", "project": "%s"}"""
                .formatted(VERTEX_REGION, Env.require("GCP_PROJECT_ID"));
        Map<String, String> claudeHeaders = Map.of("X-Upstream-Extra-Data", extra);
        var out = new ArrayList<Deployment>();
        VERTEX_CLAUDE.forEach(model -> {
            out.add(messages(Cloud.GCP, "adc", "vertexai", model, claudeHeaders));
            out.add(responsesOverMessages(Cloud.GCP, "adc", "vertexai", model, claudeHeaders));
        });
        String gptExtra = """
                {"vendor": "gcp", "region": "%s", "project": "%s"}"""
                .formatted(VERTEX_REGION, Env.require("GCP_PROJECT_ID"));
        Map<String, String> gptHeaders = Map.of("X-Upstream-Extra-Data", gptExtra);
        VERTEX_GPT.forEach(model -> {
            out.add(responses(Cloud.GCP, "adc", "openai", model, gptHeaders));
            out.add(messagesOverResponses(Cloud.GCP, "adc", model, gptHeaders));
        });
        return out;
    }

    private static List<Deployment> azure() {
        Env.Azure azure = Env.azure();
        var out = new ArrayList<Deployment>();
        // The key goes in X-Upstream-Key; without one the service takes an Azure AD token.
        for (var auth : Map.of("api-key", azure.key(), "default-credential", "").entrySet()) {
            for (var model : AZURE_CLAUDE) {
                Map<String, String> headers = azureHeaders(azure.resource() + "/anthropic/v1/messages", auth);
                out.add(messages(Cloud.AZURE, auth.getKey(), "openai", model, headers));
                out.add(responsesOverMessages(Cloud.AZURE, auth.getKey(), "openai", model, headers));
            }
            for (var model : AZURE_GPT) {
                Map<String, String> headers = azureHeaders(azure.resource() + "/openai/v1/responses", auth);
                out.add(responses(Cloud.AZURE, auth.getKey(), "openai", model, headers));
                out.add(messagesOverResponses(Cloud.AZURE, auth.getKey(), model, headers));
            }
        }
        return out;
    }

    /**
     * The Decisions API of GPT on Azure OpenAI, by API key and by {@code DefaultAzureCredential}. It is not in {@link
     * #of}: the suites of every model ask text questions and offer tools, which Decisions answers with typed answers.
     */
    static List<Deployment> decisions(Cloud cloud) {
        if (cloud != Cloud.AZURE) {
            return List.of();
        }
        Env.Azure azure = Env.azure();
        var out = new ArrayList<Deployment>();
        for (var auth : Map.of("api-key", azure.key(), "default-credential", "").entrySet()) {
            Map<String, String> headers = azureHeaders(azure.resource() + "/openai/v1/decisions", auth);
            out.add(new Deployment(
                    Cloud.AZURE,
                    Api.DECISIONS,
                    auth.getKey(),
                    "gpt-6-luna",
                    "/compat/openai/openai/v1/decisions",
                    headers));
        }
        return out;
    }

    /**
     * Gemini Decisions: Gemini Decision on Vertex AI (global endpoint, Application Default Credentials), and on the
     * Gemini API platform when {@code GEMINI_API_KEY} is set. Not in {@link #of}, for the reason {@link #decisions} is
     * not.
     */
    static List<Deployment> geminiDecisions(Cloud cloud) {
        var out = new ArrayList<Deployment>();
        if (cloud == Cloud.GCP) {
            String extra = """
                    {"region": "%s", "project": "%s"}"""
                    .formatted(VERTEX_REGION, Env.require("GCP_PROJECT_ID"));
            out.add(new Deployment(
                    Cloud.GCP,
                    Api.GEMINI_DECISIONS,
                    "adc",
                    GEMINI_DECISION,
                    GEMINI_DECISIONS_PATH,
                    Map.of("X-Upstream-Extra-Data", extra)));
            String key = Env.all().get("GEMINI_API_KEY");
            if (key != null && !key.isEmpty()) {
                Map<String, String> headers = Map.of(
                        "X-Upstream-Endpoint",
                        "https://generativelanguage.googleapis.com/v1beta/decisions",
                        "X-Upstream-Key",
                        key);
                out.add(new Deployment(
                        Cloud.GCP, Api.GEMINI_DECISIONS, "api-key", GEMINI_DECISION, GEMINI_DECISIONS_PATH, headers));
            }
        }
        return out;
    }

    /**
     * TypeSafe System One: Jev on TypeSafe's platform, when {@code TYPESAFE_API_KEY} is set, and Microsoft-Decision on
     * Microsoft Foundry (the Azure resource's deployment), by API key and by {@code DefaultAzureCredential}. Not in
     * {@link #of}, for the reason {@link #decisions} is not.
     */
    static List<Deployment> systemOne(Cloud cloud) {
        var out = new ArrayList<Deployment>();
        String path = "/compat/openai/typesafe/v1/systemone";
        if (cloud == Cloud.AZURE) {
            Env.Azure azure = Env.azure();
            for (var auth :
                    Map.of("api-key", azure.key(), "default-credential", "").entrySet()) {
                Map<String, String> headers =
                        azureHeaders(azure.resource() + "/providers/microsoft/v1/systemone", auth);
                out.add(new Deployment(Cloud.AZURE, Api.SYSTEM_ONE, auth.getKey(), AZURE_SYSTEM_ONE, path, headers));
            }
        }
        String typesafeKey = Env.all().get("TYPESAFE_API_KEY");
        if (cloud == Cloud.TYPESAFE && typesafeKey != null && !typesafeKey.isEmpty()) {
            Map<String, String> headers = Map.of(
                    "X-Upstream-Endpoint", "https://api.typesafe.ai/v1/systemone", "X-Upstream-Key", typesafeKey);
            out.add(new Deployment(Cloud.TYPESAFE, Api.SYSTEM_ONE, "api-key", "jev-latest", path, headers));
        }
        return out;
    }

    private static Map<String, String> azureHeaders(String endpoint, Map.Entry<String, String> auth) {
        var headers = new LinkedHashMap<String, String>();
        headers.put("X-Upstream-Endpoint", endpoint);
        if (!auth.getValue().isEmpty()) {
            headers.put("X-Upstream-Key", auth.getValue());
        }
        return headers;
    }

    /** The Messages API of a mount (openai, vertexai or bedrock). */
    private static Deployment messages(Cloud cloud, String via, String mount, String model, Map<String, String> h) {
        return new Deployment(cloud, Api.MESSAGES, via, model, "/compat/" + mount + "/anthropic/v1/messages", h);
    }

    private static Deployment messagesOverResponses(Cloud cloud, String via, String model, Map<String, String> h) {
        var headers = new LinkedHashMap<String, String>(h);
        headers.put("X-DIAL-DEPLOYMENT-ID", model);
        return messages(cloud, via + " (translated)", "openai", model, headers);
    }

    private static Deployment responsesOverMessages(
            Cloud cloud, String via, String mount, String model, Map<String, String> h) {
        var headers = new LinkedHashMap<String, String>(h);
        headers.put("X-DIAL-DEPLOYMENT-ID", model);
        return responses(cloud, via + " (translated)", mount, model, headers);
    }

    /** The Responses API of a mount (openai, which passes it through, or vertexai or bedrock, which translate it). */
    private static Deployment responses(
            Cloud cloud, String via, String mount, String model, Map<String, String> headers) {
        return new Deployment(cloud, Api.RESPONSES, via, model, "/compat/" + mount + "/openai/v1/responses", headers);
    }
}
