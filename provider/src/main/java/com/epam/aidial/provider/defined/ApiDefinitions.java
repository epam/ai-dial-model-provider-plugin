package com.epam.aidial.provider.defined;

public final class ApiDefinitions {

    /** {@code POST /openai/v1/decisions}: OpenAI Decisions, which Azure OpenAI serves too. */
    public static final ApiDefinition OPENAI_DECISIONS =
            new ApiDefinition("OpenAI Decisions API", "openai", "/v1/decisions", new DecisionsCaching());

    private ApiDefinitions() {}
}
