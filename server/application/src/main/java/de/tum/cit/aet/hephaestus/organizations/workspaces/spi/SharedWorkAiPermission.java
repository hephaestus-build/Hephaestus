package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/**
 * Whether a workspace permits an AI model to read its shared work, such as a board. A board can hold other people's
 * words, so the choice of the member who asks is not enough. A workspace admin permits it (ADR 0165). The answer is current: an
 * implementation keeps no cache. A read that fails throws.
 *
 * <p>Ask about a review through the review's own check, which decides whether it is shared work.
 */
public interface SharedWorkAiPermission {
    /** Why a review of a board is refused or stopped when the workspace does not permit it: one text everywhere. */
    String NOT_PERMITTED = "Board reviews are off in this workspace.";

    boolean permitsSharedWork(long workspaceId);

    /**
     * Whether the workspace takes a review of a board: it uses practices, it takes requests for a review, and it
     * permits a model to read shared work. The list of workspaces that an editor shows and each capture ask this.
     */
    default boolean takesBoardReviews(WorkspaceQueries.ReviewWorkspace workspace) {
        return workspace.features().practicesEnabled()
                && workspace.features().requestReviewsEnabled()
                && permitsSharedWork(workspace.id());
    }
}
