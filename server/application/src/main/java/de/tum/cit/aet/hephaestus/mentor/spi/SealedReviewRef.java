package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * The sealed review that a {@code REVIEW_SEALED} event names: its own job, never the review's latest, and the admission
 * that this job's seal recorded. IDs only.
 */
public record SealedReviewRef(long workspaceId, UUID reviewId, UUID jobId, String admissionDigest) {}
