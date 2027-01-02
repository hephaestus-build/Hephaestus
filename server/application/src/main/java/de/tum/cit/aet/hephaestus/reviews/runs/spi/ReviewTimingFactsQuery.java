package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReviewTimingFactsQuery {
    ReviewTimingFacts facts(long workspaceId, List<UUID> reviewIds, Instant from, Instant to);

    List<ReviewTimingFact> timelines(long workspaceId, List<UUID> reviewIds);

    List<ReviewTimingFact> window(long workspaceId, Instant from, Instant to);

    /** The reviews of a window and the facts about the same reviews, read at one moment. */
    Measured measured(long workspaceId, Instant from, Instant to);

    record Measured(List<ReviewTimingFact> timelines, ReviewTimingFacts facts) {}
}
