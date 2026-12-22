package com.epam.aidial.provider.defined;

import java.util.List;

public final class ApiDefinitions {

    /** {@code POST /openai/v1/decisions}: OpenAI Decisions, which Azure OpenAI serves too. */
    public static final ApiDefinition OPENAI_DECISIONS =
            new ApiDefinition("OpenAI Decisions API", "openai", "/v1/decisions", new DecisionsCaching());

    /**
     * {@code POST /typesafe/v1/systemone}: TypeSafe System One, which Microsoft Foundry and Databricks serve too. The
     * client opts into some of its features with {@code TypeSafe-} headers.
     */
    public static final ApiDefinition TYPESAFE_SYSTEM_ONE = new ApiDefinition(
            "TypeSafe System One API", "typesafe", "/v1/systemone", Caching.NONE, List.of("TypeSafe-"));

    /**
     * {@code POST /gemini/v1beta/decisions}: Gemini Decisions. The Gemini API platform serves it at {@code
     * /v1beta/decisions}, Vertex AI at {@code /decisions}, so {@code v1beta} is of the family. The API has no context
     * caching, so Core's breakpoint is left unanswered.
     */
    public static final ApiDefinition GEMINI_DECISIONS =
            new ApiDefinition("Gemini Decisions API", "gemini/v1beta", "/decisions", Caching.NONE);

    private ApiDefinitions() {}
}
