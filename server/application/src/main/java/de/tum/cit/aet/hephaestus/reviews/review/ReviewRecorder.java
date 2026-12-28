package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Records a planned review in the locked step of its request: the review, its practice assignments with the source
 * fingerprints they queue, and for an item review its memberships. Then it closes a review that withholds every
 * membership, or publishes {@link ReviewRequested} for any other.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewRecorder {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository memberships;
    private final Clock clock;
    private final ReviewClosure closure;
    private final ApplicationEventPublisher events;
    private final ReviewSourceReads sourceReads;
    private final FeedbackSending sending;

    private final ProjectTeamMembership teams;

    UUID record(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemSnapshot pinned,
            ReviewPlanner.Plan plan,
            ReviewSourceReads.UnlockedRead unlocked) {
        return record(request, workspace, pinned, plan, unlocked, null);
    }

    UUID record(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemSnapshot pinned,
            ReviewPlanner.Plan plan,
            ReviewSourceReads.UnlockedRead unlocked,
            @Nullable UUID savedCaseId) {
        // The request holds the workspace for update. Removing a team needs a share lock on the same row.
        var team = request.audienceTeamId();
        if (team != null && !teams.isStandingTeam(request.workspaceId(), team))
            throw new IllegalStateException("The team is not available in this workspace.");
        // A team's item is reviewed only for its team, through a setup that names it (ADR 0167 decision 1): without
        // an audience it would be recorded as a person's review.
        if (pinned.item().kind().isTeamWork() && request.audience() != ReviewAudience.TEAM)
            throw new IllegalStateException("A review of a team's item needs the team as its audience.");
        // Captured work belongs to one member: only that member's own private review reads it.
        if (pinned.item().kind().isCapturedWork()
                && (request.audience() != ReviewAudience.PERSONAL || request.requestedById() == null))
            throw new IllegalStateException("A review of a member's captured work needs that member as its reader.");
        var now = clock.instant();
        var ordered = plan.occurredAt() != null ? plan.occurredAt() : now;
        var planned = plan.planned();
        JsonNode queuedSources = null;
        if (request.kind().checksOneItem()) {
            var kinds = sourceReads.readKinds(pinned, plan.queuedDefinitions());
            queuedSources = sourceReads.queuedSources(kinds, ReviewSourceReads.fingerprints(kinds, unlocked));
        }
        var review = reviews.save(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(request.workspaceId())
                .itemId(request.itemId())
                .itemKind(pinned.item().kind().value())
                .kind(request.kind())
                .itemVersion(pinned.version().value())
                .baseVersion(pinned.version().baseVersion())
                .origin(request.origin())
                .setupId(request.setupId())
                .lineageSetupId(request.setupId())
                // Submitted work is reviewed at a version that a person sent, which every reader of it keys on.
                .versionKind(
                        pinned.item().kind().isSubmittedWork()
                                ? ReviewVersionKind.SUBMITTED_VERSION
                                : ReviewVersionKind.of(request.kind()))
                .audience(request.audience() != null ? request.audience() : NoSetupAudience.of(request.kind()))
                .audienceTeamId(request.audienceTeamId())
                .eventId(request.eventId())
                .batchId(request.batchId())
                .savedCaseId(savedCaseId)
                .requestedById(request.requestedById())
                .budgetUsd(request.budgetUsd())
                .requestKey(request.requestKey())
                .requestDigest(request.requestDigest())
                .rolloutRevision(sending.of(request.workspaceId()).pauses())
                .orderedAt(ordered)
                .createdAt(now)
                .checks(plan.checks())
                .build());
        var people = new LinkedHashSet<Holder>();
        for (var selected : planned) {
            var practice = selected.practice();
            var version = selected.version();
            var assignment = assignments.save(ReviewPractice.builder()
                    .reviewId(review.getId())
                    .workspaceId(request.workspaceId())
                    .practiceId(practice.id())
                    .practiceVersionId(version.id())
                    .level(selected.level())
                    .captureDecision(selected.reason() == null ? queuedSources : null)
                    .method(Objects.requireNonNull(plan.methods().get(practice.id())))
                    .build());
            // A practice of the item itself has its one pair from the start; a scan lists its file pairs later.
            if (selected.level() == PracticeLevel.ITEM) {
                for (long account : selected.roles())
                    people.add(new Holder(
                            selected.version().definition().path("about").asString(), account));
                var reason = selected.reason();
                memberships.save(ReviewItem.builder()
                        .workspaceId(request.workspaceId())
                        .reviewId(review.getId())
                        .practiceId(practice.id())
                        .itemId(request.itemId())
                        .itemKind(pinned.item().kind().value())
                        .itemPath(pinned.item().path())
                        .itemVersion(pinned.version().value())
                        .state(reason == null ? ReviewItemState.LISTED : ReviewItemState.WITHHELD)
                        .reason(reason)
                        .build());
                assignment.setItemsListed(1);
                assignment.setListingComplete(true);
            }
            if (selected.reason() != null) assignment.withhold(selected.reason());
        }
        if (!people.isEmpty())
            memberships.freezePeople(
                    request.workspaceId(),
                    review.getId(),
                    people.stream().map(Holder::role).toArray(String[]::new),
                    people.stream().map(Holder::account).toArray(Long[]::new));
        if (request.kind().checksOneItem()
                && memberships
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                                request.workspaceId(), review.getId())
                        .stream()
                        .allMatch(m -> m.getState() == ReviewItemState.WITHHELD)) {
            closure.close(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, now);
        } else events.publishEvent(new ReviewRequested(review.getId(), request.workspaceId()));
        return review.getId();
    }

    private record Holder(String role, long account) {}
}
