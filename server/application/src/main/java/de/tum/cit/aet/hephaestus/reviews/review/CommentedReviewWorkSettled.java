package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.UUID;

/**
 * Feedback for the work was withheld, or the mentor decided about the work, and a comment on the work requested the
 * review. The review can still run, and other feedback of it can still be posted.
 */
record CommentedReviewWorkSettled(UUID reviewId, long workspaceId) {}
