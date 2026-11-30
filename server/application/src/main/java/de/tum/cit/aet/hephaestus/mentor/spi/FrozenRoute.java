package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/**
 * The model route that an attempt's calls use, frozen once when the attempt is prepared and kept by every reclaim. Only
 * a workspace payer names its workspace.
 */
public record FrozenRoute(Payer payer, @Nullable Long workspaceId, long modelId, long connectionId) {
    public FrozenRoute {
        if ((payer == Payer.WORKSPACE) != (workspaceId != null)) {
            throw new IllegalArgumentException("Only a workspace payer names a workspace: " + payer);
        }
    }

    /** Who pays for the calls: a workspace, or the instance purse for a person's own route. */
    public enum Payer {
        WORKSPACE,
        PERSONAL_PURSE
    }
}
