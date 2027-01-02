package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.TrialRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.contract.ReviewStarted;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class RunSelection {
    private final ReviewRepository reviews;
    private final ReviewAssignmentQuery assignments;
    private final ReviewWorkflows workflows;
    private final RuntimePackages packages;
    private final OwnerScope owners;
    private final ReviewRunRepository runs;
    /** A new target carries its own ID, so a repository would first look for it. */
    private final EntityManager entities;

    private final ReviewClosure closure;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void select(ReviewRequested event) {
        long ws = event.workspaceId();
        var id = event.reviewId();
        var review = reviews.lockByIdAndWorkspaceId(id, ws).orElseThrow();
        if (review.getStatus().isTerminal()) return;
        // A converted case without its exact manifest must not fall through to a live capture.
        if (review.isSavedTrial() && (review.getSavedCaseId() == null || review.getRuntimePin() == null)) {
            closure.finish(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, clock.instant());
            return;
        }
        owners.ofWorkspaceJob(ws);
        if (!runs.findByWorkspaceIdAndReviewId(ws, id).isEmpty()) return;
        if (review.getKind() == ReviewKind.TRIAL) selectTrial(review);
        else selectWorkflows(review);
    }

    private void selectWorkflows(Review review) {
        long ws = review.getWorkspaceId();
        var id = review.getId();
        boolean selected = false;
        for (var workflow : workflows.of(ws, id)) {
            if (workflow.state() != ReviewWorkflowState.OPEN) continue;
            selected = true;
            var published = packages.runnable(ws, workflow.versionId());
            runs.save(new ReviewRun(
                    ws,
                    id,
                    published
                            .map(RuntimePackages.Published::version)
                            .orElseGet(() -> RuntimeProtocol.object()
                                    .put("blocked", "UNSUPPORTED")
                                    .put("workflow", workflow.key())),
                    published
                            .map(one -> one.content().required("dependencies"))
                            .orElseGet(JsonNodeFactory.instance::arrayNode),
                    runs.earlier(ws, review.getItemId(), id, workflow.key()).orElse(null),
                    clock.instant()));
        }
        if (selected) events.publishEvent(new ReviewStarted(ws, review.getItemId(), id));
        else closure.close(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, clock.instant());
    }

    private void selectTrial(Review review) {
        long ws = review.getWorkspaceId();
        var id = review.getId();
        var selected = assignments.executable(ws, id, review.getItemId());
        if (selected.size() != 1) {
            closure.close(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, clock.instant());
            return;
        }
        var snapshot = selected.getFirst();
        var practice = snapshot.practice();
        var pinned = packages.runnable(ws, practice.questions().workflowVersionId())
                .orElseThrow(() -> ReviewRequestRejected.trialRefused(TrialRefusal.CANNOT_RUN));
        var run = runs.save(new ReviewRun(
                ws, id, pinned.version(), pinned.content().required("dependencies"), null, clock.instant()));
        if (practice.questions().about() == null) {
            entities.persist(new ReviewTarget(
                    run,
                    practice.practiceId(),
                    practice.practiceVersionId(),
                    snapshot.id().itemId(),
                    null,
                    null));
        } else {
            if (snapshot.people().isEmpty()) throw new IllegalStateException("The selected role has no holder.");
            for (long account : snapshot.people().stream().distinct().toList())
                entities.persist(new ReviewTarget(
                        run,
                        practice.practiceId(),
                        practice.practiceVersionId(),
                        snapshot.id().itemId(),
                        account,
                        Objects.requireNonNull(practice.questions().about()).name()));
        }
    }
}
