package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.contract.ReviewStarted;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewClosure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.LinkedHashMap;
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
        var selected = assignments.executable(ws, id, review.getItemId());
        var snapshots = assignments.findForItem(
                ws,
                id,
                review.getItemId(),
                selected.stream().map(ReviewAssignmentId::practiceId).toList());
        // One read for all practices: a review can have many, and most share one package.
        var workflows = packages.active(
                ws,
                snapshots.values().stream()
                        .map(snapshot -> snapshot.practice().practiceVersionId())
                        .toList());
        var grouped = new LinkedHashMap<String, ReviewRun>();
        for (var assignment : selected) {
            var snapshot = snapshots.get(assignment.practiceId());
            if (snapshot == null) throw new IllegalStateException("A selected practice is unavailable.");
            var practice = snapshot.practice();
            var selection = workflows.get(practice.practiceVersionId());
            if (selection == null) throw new IllegalStateException("A selected practice version is unavailable.");
            var active = selection.version();
            var experiment = review.getChecks().path("experiment");
            if (review.getKind() == ReviewKind.TRIAL && review.isSavedTrial() && experiment.isObject()) {
                var key = experiment.path("workflow").asString("");
                active = packages.trial(
                        ws,
                        practice.practiceVersionId(),
                        key,
                        Long.parseLong(experiment.required("version").asString()));
                if (active.isEmpty()) throw new IllegalArgumentException("denied");
            }
            var pinned = active;
            var version = active.map(RuntimePackages.Published::version)
                    .orElseGet(() -> RuntimeProtocol.object().put("blocked", selection.reason()));
            var run = grouped.computeIfAbsent(
                    version.toString(),
                    ignored -> runs.save(new ReviewRun(
                            ws,
                            id,
                            version,
                            pinned.map(p -> p.content().required("dependencies"))
                                    .orElseGet(JsonNodeFactory.instance::arrayNode),
                            review.getKind() == ReviewKind.TRIAL || pinned.isEmpty()
                                    ? null
                                    : runs.earlier(ws, review.getItemId(), id, text(version, "workflow"))
                                            .orElse(null),
                            clock.instant())));
            if (practice.about() == null) {
                entities.persist(new ReviewTarget(
                        run, practice.practiceId(), practice.practiceVersionId(), assignment.itemId(), null, null));
            } else {
                if (snapshot.people().isEmpty()) throw new IllegalStateException("The selected role has no holder.");
                for (long account : snapshot.people().stream().distinct().toList())
                    entities.persist(new ReviewTarget(
                            run,
                            practice.practiceId(),
                            practice.practiceVersionId(),
                            assignment.itemId(),
                            account,
                            Objects.requireNonNull(practice.about()).name()));
            }
        }
        if (grouped.isEmpty())
            closure.close(review, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, clock.instant());
        else if (review.getKind() == ReviewKind.ITEM)
            events.publishEvent(new ReviewStarted(ws, review.getItemId(), id));
    }
}
