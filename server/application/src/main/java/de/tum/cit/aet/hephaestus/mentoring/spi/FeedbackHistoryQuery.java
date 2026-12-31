package de.tum.cit.aet.hephaestus.mentoring.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FeedbackHistoryQuery {
    /**
     * The developer's own feedback in the {@linkplain FeedbackState#VISIBLE_TO_DEVELOPER states they may learn of},
     * without withdrawn pieces, as their Practice profile shows it.
     */
    List<FeedbackHistoryEntry> forDeveloper(long workspaceId, long developerAccountId, Instant since, int limit);

    /**
     * {@link #forDeveloper} of the private destinations: no feedback on the work counts toward the limit. A piece counts
     * from {@code since} when it was prepared or delivered since then, so an old card that was read lately is one of
     * them.
     */
    List<FeedbackHistoryEntry> privateForDeveloper(long workspaceId, long developerAccountId, Instant since, int limit);

    /** One piece of the developer's own feedback, as {@link #forDeveloper} reads it; empty when it is not theirs. */
    Optional<FeedbackHistoryEntry> find(long workspaceId, UUID feedbackId, long developerAccountId);
}
