package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import java.util.UUID;

/** The feedback mode that a review practice recorded when its first check was admitted (ADR 0118). */
public record SealedFeedbackMode(UUID reviewId, long practiceId, FeedbackMode mode) {}
