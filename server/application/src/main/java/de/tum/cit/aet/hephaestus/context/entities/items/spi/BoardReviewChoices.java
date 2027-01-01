package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/**
 * Whether a member's own AI choice leaves a model of the workspace for their board review. The module that starts the
 * review implements it, so a capture that no review may read is refused by the rule that would refuse the review.
 */
public interface BoardReviewChoices {
    Answer forReview(long workspaceId, long accountId);

    enum Answer {
        /**
         * The member chose In-house or Cloud, and that choice does not stand in the way. Also while no review model is
         * ready at all: that is an outage and not the member's choice.
         */
        PERMITTED,
        /** The member has not chosen yet which AI may work with them. */
        NOT_CHOSEN,
        /** The member chose no AI, or every ready review model is outside their choice. */
        NOT_PERMITTED
    }
}
