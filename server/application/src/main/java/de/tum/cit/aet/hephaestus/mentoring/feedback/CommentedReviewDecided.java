package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.util.UUID;

/** Something was decided about the work of a review that a comment requested, so the comment may get its answer. */
record CommentedReviewDecided(UUID reviewId, long workspaceId) {}
