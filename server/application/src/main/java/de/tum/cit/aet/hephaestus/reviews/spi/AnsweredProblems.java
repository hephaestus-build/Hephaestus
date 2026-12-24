package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Problems whose feedback has a Disagree or Not applicable answer from the developer that still stands. */
public interface AnsweredProblems {
    /** Current and historical problems whose feedback on another review was answered before this plan began. */
    Set<UUID> answered(long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, UUID reviewId);

    /**
     * Each of the problems that the developer has answered by now, on any review, with the answer: a conversation does
     * not raise them.
     */
    Map<UUID, FeedbackResolution> answeredNow(long workspaceId, long developerId, Collection<UUID> problemIds);
}
