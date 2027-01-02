package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunAuthority {
    private final ReviewRequestTransactions transactions;
    private final ReviewRepository reviews;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final ReviewAssignmentQuery assignments;
    private final ReviewWorkflows workflows;
    private final ProductItemQuery items;
    private final ReviewMemberAiPolicy policy;
    private final Members members;
    private final PracticeReviewCoverageService coverage;
    private final WorkspaceQueries workspaces;

    private final SavedTrialInputs saved;
    private final StandingWorkspaceAccess admins;
    private final ReviewWriteGuard guard;

    /**
     * @param people whose work the questions are about; empty when they are about nobody in particular
     * @param targets what a trial checks; a Review of work has none
     * @param withheld whether no result may be stored about this person now
     */
    record Locked(
            Review review,
            ReviewRun run,
            ItemRef item,
            Set<Long> people,
            List<ReviewMethod> methods,
            List<ReviewTarget> targets,
            Map<Long, ReviewAssignmentSnapshot> assignments,
            Set<DataHandlingTier> models,
            Predicate<Long> withheld) {
        RuntimeBinding binding() {
            return RuntimeBinding.of(review, run.getRunId());
        }

        PinnedSources.Access access() {
            return RuntimeBinding.access(review, "run", run.getRunId()).forCase(review.getSavedCaseId());
        }

        /** Whether the run could store no result about anybody. Such a run does not start. */
        boolean withheldWhole() {
            return !people.isEmpty() && people.stream().allMatch(withheld);
        }

        boolean withholds(ReviewTarget target) {
            return target.getPerson() != null && withheld.test(target.getPerson());
        }

        ReviewTarget target(String id) {
            return targets.stream()
                    .filter(t -> t.getId().toString().equals(id))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("denied"));
        }

        ReviewAssignmentSnapshot assignment(ReviewTarget target) {
            return Objects.requireNonNull(assignments.get(target.getPracticeId()));
        }

        void active() {
            require(
                    !review.getStatus().isTerminal() && !review.isCancelRequested() && run.getEndedAt() == null,
                    "stale");
        }
    }

    /** A late bill is still due after revocation. This path grants no read and no new purchase. */
    <T> T settle(RuntimeBinding binding, Function<UUID, T> work) {
        long ws = binding.workspace();
        return transactions.writeOfWorkspace(ws, () -> {
            var id = runs.review(ws, binding.run()).orElseThrow(() -> new IllegalArgumentException("denied"));
            var review =
                    reviews.lockByIdAndWorkspaceId(id, ws).orElseThrow(() -> new IllegalArgumentException("denied"));
            require(binding.equals(RuntimeBinding.of(review, binding.run())), "denied");
            return work.apply(id);
        });
    }

    <T> T held(long workspace, UUID runId, Function<Locked, T> action) {
        return transactions.writeOfWorkspace(workspace, () -> lockAndApply(workspace, runId, action));
    }

    private <T> T lockAndApply(long workspace, UUID runId, Function<Locked, T> action) {
        if (!transactions.tryShareContext(workspace)) throw new IllegalStateException("Review authority is busy");
        var reviewId = runs.review(workspace, runId).orElseThrow(() -> new IllegalArgumentException("denied"));
        // A projection keeps the unlocked parent out of the persistence context.
        // Account absorption can change a recipient between the first read and the lock.
        var before = runs.audience(workspace, reviewId).orElseThrow(() -> new IllegalArgumentException("denied"));
        var recipients = runs.people(workspace, reviewId);
        Members.Audience audience;
        if (before.getAudience() == ReviewAudience.BOARD) {
            var requester = before.getRequestedById();
            if (requester == null) throw new IllegalArgumentException("denied");
            audience = new Members.Board(requester);
        } else audience = recipients.isEmpty() ? new Members.Nobody() : new Members.People(recipients);
        // A hidden person stops nothing here. The people whose results are withheld are found below.
        var answer = members.mayServeHeld(
                new Members.Work(workspace, audience, ServingUse.STARTED_REVIEW, before.getCreatedAt()));
        if (answer instanceof ServingAnswer.Wait) throw new IllegalStateException("Review authority is busy");
        if (!(answer instanceof ServingAnswer.Go go)) throw new IllegalArgumentException("denied");
        require(!guard.holdsEndedVersion(workspace, reviewId), "gone");
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspace).orElseThrow();
        if (review.getAudience() != before.getAudience()
                || !Objects.equals(review.getRequestedById(), before.getRequestedById())
                || !recipients.equals(runs.people(workspace, reviewId)))
            throw new IllegalStateException("Review recipients changed while locking");
        if (review.getKind() == ReviewKind.TRIAL) {
            var requester = review.getRequestedById();
            require(
                    requester != null && admins.mayAdminister(workspace, requester) && saved.available(review),
                    "denied");
            if (review.isSavedTrial())
                require(review.getSavedCaseId() != null && review.getRuntimePin() != null, "gone");
        }
        var run = runs.findByWorkspaceIdAndRunId(workspace, runId).orElseThrow();
        var item = items.require(workspace, review.getItemId());
        List<ReviewTarget> selected = List.of();
        Map<Long, ReviewAssignmentSnapshot> pinned = Map.of();
        List<ReviewMethod> methods;
        if (review.getKind() == ReviewKind.TRIAL) {
            selected = targets.findByWorkspaceIdAndReviewIdOrderById(workspace, reviewId).stream()
                    .filter(target -> target.getRunId().equals(runId))
                    .toList();
            pinned = tried(review, selected);
            require(
                    Long.parseLong(text(run.getVersion(), "id"))
                            == review.getChecks().path("trialWorkflowVersion").asLong(-1),
                    "stale");
            methods = pinned.values().stream()
                    .map(assignment -> assignment.practice().method())
                    .toList();
        } else {
            var method = workflows.method(workspace, reviewId, text(run.getVersion(), "workflow"));
            require(method != null, "gone");
            methods = List.of(Objects.requireNonNull(method));
        }
        require(
                policy.suppressed(workspace, reviewId, recipients, item) == null
                        && !policy.requesterLeft(workspace, reviewId)
                        && policy.permitsSharedWork(workspace, reviewId)
                        && policy.permitsAi(workspace, reviewId, recipients),
                "denied");
        var workspaceFacts = workspaces.findById(workspace).orElseThrow();
        var admission = coverage.admission(workspaceFacts);
        require(
                workspaceFacts.active() && coverage.admitsWork(workspace, admission.scope(), review.getItemId()),
                "denied");
        Predicate<Long> withheld = person ->
                !admission.eligible().contains(person) || !admission.scope().admitsPerson(person);
        var models = new HashSet<>(go.models());
        models.retainAll(policy.modelsOfRequester(workspace, reviewId));
        var locked = new Locked(review, run, item, recipients, methods, selected, pinned, models, withheld);
        // A started review goes on, and stores nothing about the withheld people.
        require(review.firstStartedAt() != null || !locked.withheldWhole(), "denied");
        return action.apply(locked);
    }

    private Map<Long, ReviewAssignmentSnapshot> tried(Review review, List<ReviewTarget> selected) {
        require(!selected.isEmpty(), "gone");
        require(selected.stream().allMatch(target -> target.getItemId() == review.getItemId()), "stale");
        var pinned = assignments.findForItem(
                review.getWorkspaceId(),
                review.getId(),
                review.getItemId(),
                selected.stream().map(ReviewTarget::getPracticeId).distinct().toList());
        for (var target : selected) {
            var a = pinned.get(target.getPracticeId());
            if (a == null
                    || a.practice().practiceVersionId() != target.getPracticeVersionId()
                    || !a.version().value().equals(review.getItemVersion()))
                throw new IllegalArgumentException("stale");
            var person = target.getPerson();
            if (person != null) {
                require(
                        a.people().contains(person)
                                && a.practice().questions().about() != null
                                && Objects.requireNonNull(
                                                a.practice().questions().about())
                                        .name()
                                        .equals(target.getRole()),
                        "denied");
            } else require(a.practice().questions().about() == null, "denied");
        }
        return pinned;
    }
}
