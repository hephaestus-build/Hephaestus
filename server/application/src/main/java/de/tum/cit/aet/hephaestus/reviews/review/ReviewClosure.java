package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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
    private final ItemEventService itemEvents;
    private final ReviewRepository reviews;
    private final ReviewPracticeQueries practices;
    private final OffPracticeMilestones offMilestones;
    private final ItemIndexService itemLocks;
    private final ReviewEnded ended;
    private final ResultRepository results;
    private final Clock clock;

    void close(Review review, ReviewStatus status, @Nullable ReviewStopReason reason, Instant at) {
        review.end(status, reason, at);
        closeMembers(review, at);
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        if (review.getKind() == ReviewKind.SCAN) reports.freeze(workspace, id);
        // A trial is no production review: it has its own signal and stays out of the review outcome meters.
        if (review.getOrigin() == ReviewOrigin.TRIAL) outcomes.trialEnded(review);
        else outcomes.ended(review);
        if ((status == ReviewStatus.COMPLETE || status == ReviewStatus.PARTIAL)
                && memberships.existsByWorkspaceIdAndReviewIdAndStateInAndResultIdIsNotNull(
                        workspace, id, List.of(ReviewItemState.JUDGED, ReviewItemState.REUSED)))
            events.publishEvent(new ReviewCompleted(id, workspace));
        if (review.getChecks().has(Review.COMMENT_ANSWER))
            events.publishEvent(new CommentRequestedReviewEnded(id, workspace));
        followUp(review);
        // Last: it can take a person's write fence, which a send of feedback takes after the item that this end locked.
        tellEnded(review);
    }

    private void tellEnded(Review review) {
        // Neither gives anybody feedback, so neither has a record of what Hephaestus said.
        if (review.getKind() != ReviewKind.ITEM || review.getOrigin() == ReviewOrigin.TRIAL) return;
        long workspace = review.getWorkspaceId();
        var id = review.getId();
        var people = new TreeSet<Long>();
        for (var member : memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, id)) {
            if (member.leftOutAtSelection()) continue;
            var detail = member.getDetail();
            if (detail != null && detail.path("developerId").isIntegralNumber())
                people.add(detail.path("developerId").asLong());
        }
        ended.reviewEnded(new ReviewEnded.End(
                workspace,
                id,
                review.getAudience() == ReviewAudience.TEAM,
                items.find(workspace, review.getItemId())
                        .map(item -> item.kind())
                        .orElse(null),
                review.getStatus(),
                review.getStopReason(),
                people,
                new HashSet<>(results.findPeopleOfNotMet(workspace, id))));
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
                    practices
                            .inUseById(
                                    workspace,
                                    listed.stream()
                                            .map(member -> member.getPracticeId())
                                            .collect(Collectors.toSet()))
                            .values());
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
     * The last review of a version to end, with no occasion of that version still waiting, asks for one follow-up
     * occasion of its item at that version when the version still owes practices: their newest review withheld them
     * because the sources moved, they never ran, or a newer review took them over and ended without measuring them. No
     * provider event would measure them before the work changes. A cancellation decides nothing about a practice, so
     * the review before it does. The occasion selects nothing itself, so its readiness edge measures only the carried
     * practices, and it reads the newest event occasion of the version, under that occasion's expiry. An occasion is
     * unique per item, name and version, so a version gets one follow-up: a practice that does not fit again stays
     * carried until a real event. A version with no event review, or whose work moved on, asks for none.
     */
    private void followUp(Review review) {
        var version = review.getItemVersion();
        // A trial measures nothing for the work, so it owes nothing and decides no follow-up.
        if (review.getKind() != ReviewKind.ITEM || review.getOrigin() == ReviewOrigin.TRIAL || version == null) return;
        long workspace = review.getWorkspaceId();
        long itemId = review.getItemId();
        // The item lock orders the ends of the version's reviews, so exactly the last one sees that none is open.
        itemLocks.lock(workspace, itemId);
        reviews.flush();
        // A review still open, or an occasion still waiting, at this version ends later and decides then.
        if (reviews.existsOtherOpenReviewAtVersion(workspace, itemId, version, review.getId())
                || itemEvents.open(workspace, itemId).stream().anyMatch(open -> version.equals(open.itemVersion()))
                || memberships
                        .owedAtVersion(workspace, itemId, version, ReviewWithholdings.FOLLOW_UP)
                        .isEmpty()) return;
        var occasion =
                reviews.newestEventOccasionAtVersion(workspace, itemId, version).orElse(null);
        if (occasion == null
                || !(items.currentWorkVersion(workspace, itemId)
                        instanceof ProductItemQuery.CurrentWorkVersion.Known(String current))
                || !current.equals(version)) return;
        var item = items.find(workspace, itemId).orElse(null);
        if (item == null) return;
        itemEvents.record(new ItemEventInput(
                workspace,
                item.itemId(),
                ItemEventName.carried(item.kind()),
                version,
                null,
                clock.instant(),
                FoundBy.SCHEDULE,
                null,
                null,
                null,
                ItemEventService.carriedFrom(occasion)));
    }

    /**
     * Ends what the closed review still holds open. It is the one place that ends a practice of an item review: done
     * exactly when its run produced a candidate ({@link ReviewItem#producedCandidate}), kept or refused, and withheld
     * otherwise, for the reason of its withheld membership or for the reason the review stopped, however far its capture
     * got. A scan keeps its listed files: its report counts them as not reached.
     */
    private void closeMembers(Review review, Instant at) {
        long workspaceId = review.getWorkspaceId();
        var reason = ReviewWithholdings.unmeasured(
                        Objects.requireNonNullElse(review.getStopReason(), ReviewStopReason.EXECUTION_INCOMPLETE))
                .name();
        var members = review.getKind() == ReviewKind.ITEM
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
            if (review.getKind() != ReviewKind.ITEM) {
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
