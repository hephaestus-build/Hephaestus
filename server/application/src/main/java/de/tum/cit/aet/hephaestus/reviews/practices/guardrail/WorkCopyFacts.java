package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the server knows about one copy on the work when it checks it. The caller reads each fact with main's own
 * check, so the guardrails never decide them a second way.
 *
 * @param reviewId the sealed review that the copy states
 * @param developerId the account whose work the copy is about
 * @param version the head of the work that the review read
 * @param workStop why the work takes no copy now, as {@code FeedbackGate} answers through
 *     {@code FeedbackPreparationStore.checkPackage}: author only, open, not a draft, no repeat; null when it takes one
 * @param publicationStop why the public history that the copy was composed from no longer holds, as
 *     {@code FeedbackHistoryQuery.publicationRefusal} answers; null when it holds
 * @param problems every admitted problem of the review, also those that the work may not show
 * @param earlierCopies the state of each of Hephaestus's own earlier copies on this work, by copy id
 * @param linkHosts the hosts that a link in the copy may point to: the work's provider and this instance
 */
public record WorkCopyFacts(
        UUID reviewId,
        long developerId,
        String version,
        @Nullable FeedbackStopReason workStop,
        @Nullable FeedbackStopReason publicationStop,
        List<ObservedProblem> problems,
        Map<UUID, FeedbackCopyState> earlierCopies,
        Set<String> linkHosts) {
    public WorkCopyFacts {
        problems = List.copyOf(problems);
        earlierCopies = Map.copyOf(earlierCopies);
        linkHosts = Set.copyOf(linkHosts);
    }
}
