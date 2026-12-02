package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import org.jspecify.annotations.Nullable;

/**
 * The model route that an attempt's calls use, frozen once when the attempt is prepared and kept by every reclaim. Only
 * a workspace payer names its workspace, and only the personal purse carries the terms it admitted: the data-handling
 * tier, the price row that its calls are billed at, and the model's limits.
 */
public record FrozenRoute(
        Payer payer,
        @Nullable Long workspaceId,
        long modelId,
        long connectionId,
        @Nullable PersonalTerms personal) {
    public FrozenRoute {
        if ((payer == Payer.WORKSPACE) != (workspaceId != null)) {
            throw new IllegalArgumentException("Only a workspace payer names a workspace: " + payer);
        }
        if ((payer == Payer.PERSONAL_PURSE) != (personal != null)) {
            throw new IllegalArgumentException("Only the personal purse carries admitted terms: " + payer);
        }
    }

    /** A route that a workspace pays for, on its own assignment. */
    public static FrozenRoute workspace(long workspaceId, long modelId, long connectionId) {
        return new FrozenRoute(Payer.WORKSPACE, workspaceId, modelId, connectionId, null);
    }

    /** The route that personal admission froze for a person's own question. */
    public static FrozenRoute personal(PersonalRoute route) {
        return new FrozenRoute(
                Payer.PERSONAL_PURSE,
                null,
                route.modelId(),
                route.connectionId(),
                new PersonalTerms(route.tier(), route.priceId(), route.contextWindowTokens(), route.maxOutputTokens()));
    }

    /** Who pays for the calls: a workspace, or the instance purse for a person's own route. */
    public enum Payer {
        WORKSPACE,
        PERSONAL_PURSE
    }

    /** What personal admission froze beside the model and connection; the limits are in tokens. */
    public record PersonalTerms(DataHandlingTier tier, long priceId, int contextWindowTokens, int maxOutputTokens) {}
}
