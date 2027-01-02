package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Records a planned review in the locked step of its request. Then it closes a review that runs nothing, or publishes
 * {@link ReviewRequested} for any other.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewRecorder {
    private final ReviewRepository reviews;
    private final ReviewItemRepository memberships;
    private final ReviewWorkflows workflows;
    private final ReviewPlanner planner;
    /** The rows of a new review carry their own keys, so a repository would first look for each one. */
    private final EntityManager entities;

    private final Clock clock;
    private final ReviewClosure closure;
    private final ApplicationEventPublisher events;
    private final FeedbackSending sending;
    private final JsonMapper json;

    UUID record(ReviewRequest request, ItemSnapshot pinned, ReviewPlanner.Plan plan) {
        var review = create(request, pinned, plan.eventRecordedAt(), plan.checks(), null);
        long workspaceId = request.workspaceId();
        var people = new LinkedHashSet<Holder>();
        for (var selected : plan.planned()) {
            var workflow = selected.workflow();
            workflows.add(
                    workspaceId,
                    review.getId(),
                    workflow.key(),
                    workflow.versionId(),
                    planner.method(workflow.needsModel(), plan.models()),
                    selected.reason());
            if (selected.reason() == null)
                selected.people()
                        .forEach(
                                (role, accounts) -> accounts.forEach(account -> people.add(new Holder(role, account))));
        }
        freeze(review, people);
        if (plan.planned().stream().allMatch(selected -> selected.reason() != null))
            closure.close(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, clock.instant());
        else events.publishEvent(new ReviewRequested(review.getId(), workspaceId));
        return review.getId();
    }

    UUID recordTrial(
            ReviewRequest request,
            ItemSnapshot pinned,
            TrialPlanner.Plan plan,
            ObjectNode checks,
            @Nullable UUID savedCaseId) {
        checks.put("trialWorkflowVersion", plan.questions().workflowVersionId());
        var review = create(request, pinned, null, checks, savedCaseId);
        long practice = plan.version().entryId();
        var about = plan.questions().about();
        entities.persist(ReviewPractice.builder()
                .reviewId(review.getId())
                .workspaceId(request.workspaceId())
                .practiceId(practice)
                .practiceVersionId(plan.version().id())
                .about(about)
                .method(plan.method())
                .build());
        entities.persist(ReviewItem.builder()
                .workspaceId(request.workspaceId())
                .reviewId(review.getId())
                .practiceId(practice)
                .itemId(request.itemId())
                .itemKind(pinned.item().kind().value())
                .itemVersion(pinned.version().value())
                .state(ReviewItemState.LISTED)
                .build());
        var people = new LinkedHashSet<Holder>();
        if (about != null) for (long account : plan.people()) people.add(new Holder(about, account));
        freeze(review, people);
        events.publishEvent(new ReviewRequested(review.getId(), request.workspaceId()));
        return review.getId();
    }

    private Review create(
            ReviewRequest request,
            ItemSnapshot pinned,
            @Nullable Instant eventRecordedAt,
            ObjectNode checks,
            @Nullable UUID savedCaseId) {
        // A review of a board is for who opens that board, and it reads the version that its requester sent.
        if (pinned.item().kind().isCapturedWork() != (request.audience() == ReviewAudience.BOARD)
                || (request.audience() == ReviewAudience.BOARD && request.requestedById() == null))
            throw new IllegalStateException("A review of a board needs the board as its audience and a requester.");
        var now = clock.instant();
        var ordered = eventRecordedAt != null ? eventRecordedAt : now;
        var cause = request.cause();
        var question = request.question();
        // The rows below name the review in statements of their own.
        return reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(request.workspaceId())
                .itemId(request.itemId())
                .itemKind(pinned.item().kind().value())
                .kind(request.kind())
                .itemVersion(pinned.version().value())
                .baseVersion(pinned.version().baseVersion())
                .origin(request.origin())
                // A board is reviewed at a version that a person sent, which every reader of it keys on.
                .versionKind(
                        pinned.item().kind().isCapturedWork()
                                ? ReviewVersionKind.SUBMITTED_VERSION
                                : ReviewVersionKind.ITEM_REVISION)
                .audience(request.audience() != null ? request.audience() : DefaultAudience.of(request.kind()))
                .eventId(request.eventId())
                .batchId(request.batchId())
                .savedCaseId(savedCaseId)
                .requestedById(request.requestedById())
                .causeSource(cause == null ? null : cause.source())
                .causeId(cause == null ? null : cause.id())
                .causeRoot(cause == null ? null : cause.root())
                .question(question == null ? null : question.words())
                .questionSources(question == null ? null : json.valueToTree(question.sources()))
                .requestKey(request.requestKey())
                .requestDigest(request.requestDigest())
                .rolloutRevision(sending.of(request.workspaceId()).timesOff())
                .orderedAt(ordered)
                .createdAt(now)
                .checks(checks)
                .build());
    }

    private void freeze(Review review, Collection<Holder> people) {
        if (!people.isEmpty())
            memberships.freezePeople(
                    review.getWorkspaceId(),
                    review.getId(),
                    people.stream().map(holder -> holder.role().name()).toArray(String[]::new),
                    people.stream().map(Holder::account).toArray(Long[]::new));
    }

    private record Holder(AboutRole role, long account) {}
}
