package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.io.Serial;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

/**
 * No account whose work enters an invocation may be erased or have chosen No AI, and the frozen route must be one that
 * {@link RunModelRoutes#allowsInReview} permits for each of them.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// The claim reads this policy inside its own transaction and fails a job whose frozen inputs are unavailable. Marking
// that transaction rollback-only for the exception would undo the failure, so the job would be claimed again forever.
// A scan closes in the transaction that read its next file's binding: an unattributed source must not undo it either.
@Transactional(
        readOnly = true,
        noRollbackFor = {JobPreparationException.class, ReviewMemberAiPolicy.SourceAttributionUnknown.class})
@NamedInterface(name = "jobs", propagate = false)
public class ReviewMemberAiPolicy {
    private final RunModelRoutes routing;
    private final RunModelAdmission models;
    private final MemberAiPreferences preferences;
    private final PersonProcessingSuppression suppression;
    private final SourceSuppressions sourceSuppressions;
    private final ReviewJobAssignments assignments;
    private final TeamAiReviewCheck teamAi;

    /** The model route of the job; none for a review that its members or the team AI rule keep from every model. */
    public Optional<ModelRoute> route(ReviewJob job) {
        if (!permitsReview(job) || !permitsTeamWork(job.getWorkspaceId(), job.getReviewId())) return Optional.empty();
        return routing.routeForPeople(job.getWorkspaceId(), RunModelUse.PRACTICE_REVIEW, people(assignments.load(job)));
    }

    public Optional<ModelRoute> route(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        if (!permitsReview(job, assigned) || !permitsTeamWork(job.getWorkspaceId(), job.getReviewId()))
            return Optional.empty();
        return routing.routeForPeople(job.getWorkspaceId(), RunModelUse.PRACTICE_REVIEW, people(assigned));
    }

    /**
     * As {@link #route(ReviewJob)}, for the assignments that a scan selects next. It throws
     * {@link SourceAttributionUnknown} when no owner attributes the kind of a selected source, so that the scan records
     * that cause and not an unavailable model.
     */
    public Optional<ModelRoute> route(long workspaceId, UUID reviewId, List<ReviewAssignmentId> selected) {
        if (!permitsTeamWork(workspaceId, reviewId)) return Optional.empty();
        var pinned = assignments.load(
                workspaceId, reviewId, new ReviewJobInput(selected.getFirst().itemId(), selected));
        var cause = suppressionCause(workspaceId, pinned);
        if (cause == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN) throw new SourceAttributionUnknown();
        if (cause != null) return Optional.empty();
        List<@Nullable Long> people = new ArrayList<>();
        for (var assignment : pinned)
            if (!people.contains(assignment.developerId())) people.add(assignment.developerId());
        if (people.stream()
                .anyMatch(person ->
                        person != null && !preferences.forDeveloper(person).permitsAi())) return Optional.empty();
        return routing.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, people);
    }

    /**
     * Whether the workspace has a ready review model, and the AI choice of a person of the job keeps every one from it.
     * An empty {@link #route(ReviewJob, List)} that this does not explain has no ready model behind it, or a person
     * under erasure. A team AI rule that refuses the work is no cause here: the claim checks that rule earlier.
     */
    public boolean choiceExcludesEveryReadyModel(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return routing.choiceExcludesEveryReadyModel(
                job.getWorkspaceId(), RunModelUse.PRACTICE_REVIEW, people(assigned));
    }

    /**
     * Whether the team AI rule keeps the review from every model ({@link TeamAiReviewCheck}), read in a transaction of its
     * own. A read that fails throws, and only its own transaction rolls back: the caller can still put its work back
     * without recording a team reason.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean refusesTeamWork(long workspaceId, UUID reviewId) {
        return !permitsTeamWork(workspaceId, reviewId);
    }

    private boolean permitsTeamWork(long workspaceId, UUID reviewId) {
        try {
            return teamAi.permits(workspaceId, reviewId);
        } catch (RuntimeException failure) {
            throw new TeamAiRuleUnreadable(failure);
        }
    }

    /** The team AI rule could not be read: no answer, so the work waits and records no team reason. */
    public static final class TeamAiRuleUnreadable extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public TeamAiRuleUnreadable(Throwable cause) {
            super("The team AI rule could not be read", cause);
        }
    }

    /** No owner attributes the kind of a source that a scan selected: nothing was erased, and no model may read it. */
    public static final class SourceAttributionUnknown extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public SourceAttributionUnknown() {
            super("No owner attributes the kind of a selected source");
        }
    }

    /**
     * Whether the person's AI choice keeps the job's own model from their work. A model that no longer serves anybody is
     * an outage and no refusal.
     */
    public boolean choiceExcludesModel(ReviewJob job, long accountId) {
        var model = models.read(job.getConfigSnapshot()).target();
        return routing.allowsInReview(job.getWorkspaceId(), null, model)
                && !routing.allowsInReview(job.getWorkspaceId(), accountId, model);
    }

    public boolean isJobSuppressed(ReviewJob job) {
        // A job under erasure is suppressed before its assignments are read: erasure can remove its review first.
        return job.inputsErased() || suppression.isReviewJobSuppressed(job.getId());
    }

    /**
     * Why the claim cancels the job before it reads any work: an assigned developer or a source names a restricted
     * person, or no owner attributes a source's kind, so nobody can prove that it names none. Null while neither holds.
     */
    public @Nullable ReviewJobCancellationReason suppressedAssignment(
            ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return suppressionCause(job.getWorkspaceId(), assigned);
    }

    public boolean permitsReview(ReviewJob job) {
        return !isJobSuppressed(job) && permitsPeopleAndSources(job, assignments.load(job));
    }

    public boolean permitsReview(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return !isJobSuppressed(job) && permitsPeopleAndSources(job, assigned);
    }

    private boolean permitsPeopleAndSources(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return !suppressed(job.getWorkspaceId(), assigned) && permitsAi(people(assigned));
    }

    /** Whether a model call of the job may use {@code model}; it reads the job's call fields, never its capture. */
    public boolean allows(ReviewJobRepository.ReviewJobCall job, ModelTarget model) {
        if (suppression.isReviewJobSuppressed(job.id())) return false;
        var loaded = assignments.load(job.workspaceId(), job.reviewId(), job.input());
        var people = people(loaded);
        return !suppressed(job.workspaceId(), loaded)
                && permitsAi(people)
                && people.stream().allMatch(person -> routing.allowsInReview(job.workspaceId(), person, model));
    }

    private boolean suppressed(long workspaceId, List<ReviewAssignmentSnapshot> loaded) {
        return suppressionCause(workspaceId, loaded) != null;
    }

    /**
     * Why a person's restriction or an unattributed source suppresses the assignments, or null. A restriction wins over
     * an unattributed source in any assignment: the job then records the erasure, which is the stronger cause.
     */
    private @Nullable ReviewJobCancellationReason suppressionCause(
            long workspaceId, List<ReviewAssignmentSnapshot> loaded) {
        ReviewJobCancellationReason cause = null;
        for (var assignment : loaded) {
            var developer = assignment.developerId();
            if (developer != null && suppression.isAccountSuppressed(developer))
                return ReviewJobCancellationReason.PERSON_DATA_ERASED;
            var source = assignment.item().sourceId();
            if (source == null) continue;
            switch (sourceSuppressions.cause(
                    workspaceId, assignment.item().kind().value(), source)) {
                case NONE -> {}
                case PERSON_RESTRICTED -> {
                    return ReviewJobCancellationReason.PERSON_DATA_ERASED;
                }
                case ATTRIBUTION_UNKNOWN -> cause = ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN;
            }
        }
        return cause;
    }

    private boolean permitsAi(List<@Nullable Long> people) {
        return people.stream()
                .allMatch(person ->
                        person == null || preferences.forDeveloper(person).permitsAi());
    }

    public boolean allowsResult(ReviewJob job) {
        return permitsReview(job)
                && people(assignments.load(job)).stream().allMatch(person -> allowsPerson(job, person));
    }

    public boolean allowsPerson(ReviewJob job, @Nullable Long accountId) {
        if (accountId != null && suppression.isAccountSuppressed(accountId)) return false;
        if (accountId != null && !preferences.forDeveloper(accountId).permitsAi()) return false;
        try {
            return routing.allowsInReview(
                    job.getWorkspaceId(),
                    accountId,
                    models.read(job.getConfigSnapshot()).target());
        } catch (IllegalArgumentException | IllegalStateException | JacksonException invalid) {
            return false;
        }
    }

    private static List<@Nullable Long> people(List<ReviewAssignmentSnapshot> loaded) {
        List<@Nullable Long> people = new ArrayList<>();
        for (var assignment : loaded) {
            Long developer = assignment.developerId();
            if (!people.contains(developer)) people.add(developer);
        }
        return people;
    }
}
