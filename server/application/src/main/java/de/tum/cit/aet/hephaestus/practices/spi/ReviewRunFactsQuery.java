package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Optional;
import java.util.UUID;

/** What a review's run used, for a trial read that a benchmark scores (ADR 0165, amendment of 2026-12-06). */
public interface ReviewRunFactsQuery {
    /** What the review's latest job ran on: its requested and answered models, its latency and its limitations. */
    Optional<ReviewRunFacts> runFacts(long workspaceId, UUID reviewId);
}
