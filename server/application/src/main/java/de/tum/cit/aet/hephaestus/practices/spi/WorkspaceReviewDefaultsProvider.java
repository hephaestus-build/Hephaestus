package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import org.jspecify.annotations.Nullable;

/** A workspace deleted between reads resolves to {@link WorkspaceReviewDefaults#UNSET}. */
public interface WorkspaceReviewDefaultsProvider {

    WorkspaceReviewDefaults forWorkspace(Long workspaceId);

    /** The stored mode, or {@code null} if absent. {@link #forWorkspace} returns the effective mode and switch. */
    @Nullable
    FeedbackMode rawDefaultFeedbackMode(Long workspaceId);
}
