package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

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

    /**
     * The developer's delivered feedback on the work of one item, from reviews other than {@code excludedReviewId},
     * newest first: the public history that the review on the work reads. The query selects only those rows, so no
     * private row of the developer is read or counts toward the limit (ADR 0121 decision 4). Feedback of a review from
     * before the start of the review history is left out. Empty when the developer is not an active, visible member.
     */
    List<FeedbackHistoryEntry> deliveredOnWork(
            long workspaceId, long itemId, long developerAccountId, UUID excludedReviewId, int limit);

    /**
     * Private feedback delivered to one developer, and conversation feedback still queued for them, on exactly the
     * {@code routes} given: a row is read only on its own destination and when it rests on that route's practice.
     * Delivered conversation feedback has its prepared words, not those of the answer that showed it. Of another review
     * than {@code readerId} from before the start of the review history, only queued feedback is read, without its words, so
     * that a new piece can replace it. Empty when the developer is not an active member, which is a read not made, not
     * an empty history.
     */
    Optional<PrivateFeedbackHistory> forPrivateComposition(
            long workspaceId,
            UUID readerId,
            long developerAccountId,
            Collection<PrivateFeedbackHistory.Route> routes,
            int limit);

    /** One piece of the developer's own feedback, as {@link #forDeveloper} reads it; empty when it is not theirs. */
    Optional<FeedbackHistoryEntry> find(long workspaceId, UUID feedbackId, long developerAccountId);

    /** The publication context of the same read; issue it inside the snapshot that reads the history page. */
    String publicationContext(long workspaceId, long itemId, UUID reviewId, Collection<Long> developerIds);

    /** Why a public piece composed from {@code publicationContext} cannot be prepared now. */
    Optional<FeedbackStopReason> publicationRefusal(
            long workspaceId, long itemId, UUID reviewId, long developerId, @Nullable String publicationContext);

    /** Whether {@code summary} repeats the developer's last summary on the work, so preparation would withhold it. */
    boolean repeatsLastSummary(long workspaceId, long itemId, long developerId, String summary);
}
