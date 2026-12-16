package com.epam.aidial.provider.translation;

import com.anthropic.models.beta.messages.MessageCreateParams;
import com.openai.models.responses.ResponseCreateParams;
import java.util.Optional;

/** The service tiers the two APIs share: {@code auto}, and the tier that is only the standard one. */
final class ServiceTiers {

    private ServiceTiers() {}

    /** Empty for a tier of the Messages API the Responses API has no word for. */
    static Optional<ResponseCreateParams.ServiceTier> toResponses(MessageCreateParams.ServiceTier tier) {
        return switch (tier.value()) {
            case AUTO -> Optional.of(ResponseCreateParams.ServiceTier.AUTO);
            case STANDARD_ONLY -> Optional.of(ResponseCreateParams.ServiceTier.DEFAULT);
            case _UNKNOWN -> Optional.empty();
        };
    }

    /** Empty for a tier of the Responses API the Messages API has no word for ({@code flex}, {@code priority}, ...). */
    static Optional<MessageCreateParams.ServiceTier> toMessages(ResponseCreateParams.ServiceTier tier) {
        return switch (tier.value()) {
            case AUTO -> Optional.of(MessageCreateParams.ServiceTier.AUTO);
            case DEFAULT -> Optional.of(MessageCreateParams.ServiceTier.STANDARD_ONLY);
            default -> Optional.empty();
        };
    }
}
