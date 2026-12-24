package de.tum.cit.aet.hephaestus.work.spi;

/**
 * Whether a member's own AI choice leaves a model of the workspace for their private review. The module that starts the
 * review implements it, so a capture that no review may read is refused by the rule that would refuse the review.
 */
public interface PrivateReviewChoices {
    /** False when the member has not chosen, chose no AI, or allows only in-house AI and none is ready. */
    boolean permitReview(long workspaceId, long accountId);
}
