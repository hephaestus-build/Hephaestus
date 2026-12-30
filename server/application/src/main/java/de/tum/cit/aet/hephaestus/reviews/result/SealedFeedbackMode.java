package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The feedback mode that a review practice recorded when its first observation was admitted (ADR 0118). */
@NamedInterface(name = "result", propagate = false)
public record SealedFeedbackMode(UUID reviewId, long practiceId, FeedbackMode mode) {}
