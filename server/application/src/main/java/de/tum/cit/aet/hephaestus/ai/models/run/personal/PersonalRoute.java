package de.tum.cit.aet.hephaestus.ai.models.run.personal;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;

/**
 * The frozen route of a personal attempt, as plain values. The instance's personal purse pays for it. {@code priceId}
 * names the model's price row at admission, which its calls are billed at. {@code contextWindowTokens} and
 * {@code maxOutputTokens} are the model's effective limits at admission, in tokens as the model catalog counts them,
 * both known and positive.
 */
public record PersonalRoute(
        long accountId,
        long modelId,
        long connectionId,
        DataHandlingTier tier,
        long priceId,
        int contextWindowTokens,
        int maxOutputTokens) {}
