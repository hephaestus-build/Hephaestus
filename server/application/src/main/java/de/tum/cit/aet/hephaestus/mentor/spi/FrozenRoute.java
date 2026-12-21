package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import org.jspecify.annotations.Nullable;

/**
 * The model route that an attempt's calls use, frozen once when the attempt is prepared and kept by every reclaim. Only
 * a workspace payer names its workspace, and only the personal purse carries the terms it admitted: the data-handling
 * tier, the price row that its calls are billed at, and the model's limits. The catalog names which catalog numbers
 * the model and connection, so a route never matches a model of the other catalog with the same ids.
 */
public record FrozenRoute(
        Payer payer,
        @Nullable Long workspaceId,
        ModelCatalog catalog,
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
        if (payer == Payer.PERSONAL_PURSE && catalog != ModelCatalog.INSTANCE) {
            throw new IllegalArgumentException("The personal purse pays only for an instance model: " + catalog);
        }
    }

    /** A route that a workspace pays for, on its own assignment, to a model of either catalog. */
    public static FrozenRoute workspace(long workspaceId, ModelCatalog catalog, long modelId, long connectionId) {
        return new FrozenRoute(Payer.WORKSPACE, workspaceId, catalog, modelId, connectionId, null);
    }

    /** The route that personal admission froze for a person's own question. */
    public static FrozenRoute personal(PersonalRoute route) {
        return new FrozenRoute(
                Payer.PERSONAL_PURSE,
                null,
                ModelCatalog.INSTANCE,
                route.modelId(),
                route.connectionId(),
                new PersonalTerms(route.tier(), route.priceId(), route.contextWindowTokens(), route.maxOutputTokens()));
    }

    /** The personal route that {@link #personal} froze for the account, which its calls' credential names. */
    public PersonalRoute personalRoute(long accountId) {
        @Nullable PersonalTerms terms = personal;
        if (terms == null) throw new IllegalStateException("Only the personal purse has a personal route: " + payer);
        return new PersonalRoute(
                accountId,
                modelId,
                connectionId,
                terms.tier(),
                terms.priceId(),
                terms.contextWindowTokens(),
                terms.maxOutputTokens());
    }

    /** Who pays for the calls: a workspace, or the instance purse for a person's own route. */
    public enum Payer {
        WORKSPACE,
        PERSONAL_PURSE
    }

    /** What personal admission froze beside the model and connection; the limits are in tokens. */
    public record PersonalTerms(DataHandlingTier tier, long priceId, int contextWindowTokens, int maxOutputTokens) {}
}
