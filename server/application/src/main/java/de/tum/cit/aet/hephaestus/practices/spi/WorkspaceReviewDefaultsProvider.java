package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import org.jspecify.annotations.Nullable;

/** A workspace deleted between reads resolves to {@link WorkspaceReviewDefaults#UNSET}. */
public interface WorkspaceReviewDefaultsProvider {

    WorkspaceReviewDefaults forWorkspace(Long workspaceId);

    /**
     * The autonomy this workspace actually stored, or {@code null} when it has never chosen one — distinct from
     * {@link #forWorkspace}, which answers what is in force rather than whether anybody decided it.
     */
    @Nullable
    FeedbackMode rawDefaultFeedbackMode(Long workspaceId);
}
