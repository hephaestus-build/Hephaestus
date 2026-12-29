package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** The end of a review and its children, inside the caller's locked transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewClosure {
    private final ReviewItemRepository memberships;
    private final ReviewPracticeRepository assignments;
    private final ScanReportService reports;
    private final ReviewOutcomeMeters outcomes;
    private final ApplicationEventPublisher events;
    private final ProductItemQuery items;
    private final ReviewFollowUp followUp;
    private final OffPracticeMilestones offMilestones;
    private final ReviewEnded ended;
    private final ResultRepository results;
    private final ReviewReaderOutcomes feedbackOutcomes;

    void withholdListed(Review review, List<ReviewItem> listed, String reason, String message, Instant at) {
        for (var member : listed) member.withhold(reason, message, at);
        var withheld = listed.stream().map(ReviewItem::getPracticeId).collect(Collectors.toSet());
        for (var assignment : assignments.lockAssignments(review.getWorkspaceId(), review.getId()))
            if (withheld.contains(assignment.getPracticeId()) && assignment.getStatus() == ReviewPracticeStatus.QUEUED)
                assignment.withhold(reason);
    }

    void close(Review review, ReviewStatus status, @Nullable ReviewStopReason reason, Instant at) {
        close(review, status, reason, at, false);
    }

    void close(
            Review review,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            Instant at,
            boolean completedAndSealed) {
        review.end(status, reason, at);
        closeMembers(review, at);
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        if (review.getKind() == ReviewKind.SCAN) reports.freeze(workspace, id);
        // A trial is no production review: it has its own signal and stays out of the review outcome meters.
        if (review.getKind() == ReviewKind.TRIAL) outcomes.trialEnded(review);
        else outcomes.ended(review);
        if ((status == ReviewStatus.COMPLETE || status == ReviewStatus.PARTIAL)
                && memberships.existsByWorkspaceIdAndReviewIdAndStateIn(workspace, id, List.of(ReviewItemState.JUDGED)))
            events.publishEvent(new ReviewCompleted(id, workspace));
        followUp.askIfOwed(review);
        // Last: it can take a person's write fence, which a send of feedback takes after the item that this end locked.
        tellEnded(review, completedAndSealed);
    }

    void stopOpenFeedback(Review review) {
        ended.stopOpenFeedback(review.getWorkspaceId(), review.getId());
    }

    private void tellEnded(Review review, boolean completedAndSealed) {
        // Neither gives anybody feedback, so neither has a record of what Hephaestus said.
        if (review.getKind() != ReviewKind.ITEM) return;
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        var people = new TreeSet<>(memberships.people(workspace, id));
        var notMet = new HashSet<>(results.findPeopleOfNotMet(workspace, id));
        var writing = review.getFeedbackWriting() == null
                ? Map.<Long, FeedbackWriting>of()
                : feedbackOutcomes.forReview(workspace, id);
        var notWritten = writing.isEmpty() && review.getFeedbackWriting() == FeedbackWriting.FAILED
                ? notMet
                : writing.entrySet().stream()
                        .filter(entry -> entry.getValue() == FeedbackWriting.FAILED)
                        .map(Map.Entry::getKey)
                        .collect(Collectors.toSet());
        var unavailable = ReviewFeedbackWriting.hasUnavailableModel(review)
                ? ReviewEnded.FeedbackUnavailable.MODEL_UNAVAILABLE
                : completedAndSealed && review.getOrigin() == ReviewOrigin.BACKFILL
                        ? ReviewEnded.FeedbackUnavailable.OBSERVATIONS_ONLY
                        : null;
        ended.reviewEnded(new ReviewEnded.End(
                workspace,
                id,
                review.getAudience() == ReviewAudience.BOARD,
                items.find(workspace, review.getItemId())
                        .map(item -> item.kind())
                        .orElse(null),
                review.getStatus(),
                review.getStopReason(),
                completedAndSealed,
                people,
                notMet,
                notWritten,
                review.getChecks().path(ReviewFeedbackWriting.WORK_FAILED).asBoolean(false),
                unavailable));
    }

    /**
     * Ends a queued event review that newer occasions of its item replace before it starts. A practice that those
     * occasions leave out until a milestone is not replaced, since no newer review measures it: its own sources moved,
     * and the next readiness edge that it is owed at, or the next milestone, selects it again. When that holds for every
     * practice, nothing replaces the review either.
     *
     * @return the review's stop reason: {@code REPLACED}, or {@code SOURCES_MOVED} when every practice waits for a
     *     milestone
     */
    ReviewStopReason replace(Review review, ItemKind kind, Collection<ItemEventName> newer, Instant at) {
        long workspace = review.getWorkspaceId();
        var stop = ReviewStopReason.REPLACED;
        if (offMilestones.continuing(kind, newer)) {
            var listed =
                    memberships
                            .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, review.getId())
                            .stream()
                            .filter(member -> member.getState() == ReviewItemState.LISTED)
                            .toList();
            var waiting = offMilestones.waitingForAMilestone(
                    workspace,
                    kind,
                    listed.stream().map(member -> member.getPracticeId()).collect(Collectors.toSet()));
            for (var member : listed)
                if (waiting.contains(member.getPracticeId()))
                    member.withhold(
                            ReviewStopReason.SOURCES_MOVED.name(),
                            "A source that this practice reads changed before it started.",
                            at);
            for (var assignment : assignments.lockAssignments(workspace, review.getId()))
                if (assignment.getStatus() == ReviewPracticeStatus.QUEUED
                        && waiting.contains(assignment.getPracticeId()))
                    assignment.withhold(ReviewStopReason.SOURCES_MOVED.name());
            if (!listed.isEmpty() && listed.stream().allMatch(member -> waiting.contains(member.getPracticeId())))
                stop = ReviewStopReason.SOURCES_MOVED;
        }
        close(review, ReviewStatus.CANCELLED, stop, at);
        return stop;
    }

    /**
     * Ends what the closed review still holds open. It is the one place that ends a practice of an item review: done
     * exactly when its run produced a candidate ({@link ReviewItem#producedCandidate}), kept or refused, and withheld
     * otherwise, for the reason of its withheld membership or for the reason the review stopped, however far its capture
     * got. A scan keeps its listed files: its report counts them as not reached. A practice that no file started is withheld.
     */
    private void closeMembers(Review review, Instant at) {
        long workspaceId = review.getWorkspaceId();
        var reason = ReviewWithholdings.unmeasured(
                        Objects.requireNonNullElse(review.getStopReason(), ReviewStopReason.EXECUTION_INCOMPLETE))
                .name();
        var members = review.getKind().checksOneItem()
                ? memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, review.getId())
                : List.<ReviewItem>of();
        for (var member : members) {
            if (member.getState() != ReviewItemState.LISTED) continue;
            member.withhold(
                    reason,
                    review.getStopReason() == ReviewStopReason.REPLACED
                            ? "A newer update of the work replaced this review before it started."
                            : "The review ended before this practice was measured.",
                    at);
        }
        var byPractice = members.stream().collect(Collectors.groupingBy(ReviewItem::getPracticeId));
        for (var assignment : assignments.lockAssignments(workspaceId, review.getId())) {
            var status = assignment.getStatus();
            if (status == ReviewPracticeStatus.DONE
                    || status == ReviewPracticeStatus.WITHHELD
                    || status == ReviewPracticeStatus.FAILED) continue;
            if (review.getKind() == ReviewKind.SCAN) {
                if (status == ReviewPracticeStatus.QUEUED) assignment.withhold(reason);
                else assignment.finish();
                continue;
            }
            // A queued practice follows the same rule: a failed preparation or an ended version can withhold its
            // membership before capture decides the practice.
            var own = byPractice.getOrDefault(assignment.getPracticeId(), List.of());
            if (own.stream().anyMatch(ReviewItem::producedCandidate)) assignment.finish();
            else
                assignment.withhold(own.stream()
                        .map(ReviewItem::getReason)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(reason));
        }
    }
}
