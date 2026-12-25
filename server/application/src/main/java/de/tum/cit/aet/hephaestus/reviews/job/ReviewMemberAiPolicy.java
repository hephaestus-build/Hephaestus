package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.spi.PrivateReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

/**
 * No account whose work enters an invocation may be erased or have chosen No AI, and the frozen route must be one that
 * {@link ReviewModelScope} permits. The member who asked for a private review is such an account too, although no
 * assignment and no result names them.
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
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final ReviewJobAssignments assignments;
    private final TeamAiReviewCheck teamAi;
    private final PrivateReviewRequesters requesters;

    /** The model route of the job; none for a review that its members or the team AI rule keep from every model. */
    public Optional<ModelRoute> route(ReviewJob job) {
        if (!permitsReview(job) || !permitsTeamWork(job.getWorkspaceId(), job.getReviewId())) return Optional.empty();
        return scope(job, assignments.load(job)).route(routing, job.getWorkspaceId());
    }

    public Optional<ModelRoute> route(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        if (!permitsReview(job, assigned) || !permitsTeamWork(job.getWorkspaceId(), job.getReviewId()))
            return Optional.empty();
        return scope(job, assigned).route(routing, job.getWorkspaceId());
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
        // A scan is never a private review, so it has no requester whose choice decides.
        var people = people(pinned);
        return permitsAi(people) ? ReviewModelScope.of(null, people).route(routing, workspaceId) : Optional.empty();
    }

    /**
     * Whether the workspace has a ready review model, and the AI choice of a person of the job keeps every one from it.
     * An empty {@link #route(ReviewJob, List)} that this does not explain has no ready model behind it, or a person
     * under erasure. A team AI rule that refuses the work is no cause here: the claim checks that rule earlier.
     */
    public boolean choiceExcludesEveryReadyModel(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return scope(job, assigned).choiceExcludesEveryReadyModel(routing, job.getWorkspaceId());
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
        return job.inputsErased()
                || removals.held(Removals.Held.REVIEW_JOB, Set.of(job.getId())).contains(job.getId());
    }

    /**
     * Why the claim cancels the job before it reads any work: an assigned developer or a source names a restricted
     * person, or no owner attributes a source's kind, so nobody can prove that it names none. Null while neither holds.
     */
    public @Nullable ReviewJobCancellationReason suppressedAssignment(
            ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        var requester =
                requesters.requesterOf(job.getWorkspaceId(), job.getReviewId()).orElse(null);
        // The account goes from the review when the person's data is removed.
        if (requester != null && erased(requester)) return ReviewJobCancellationReason.PERSON_DATA_ERASED;
        return suppressionCause(job.getWorkspaceId(), assigned);
    }

    /**
     * Whether the member who asked for the job's private review is a current member no more. Nobody can read the review
     * then, so it reads no work. False for every review that is not private.
     */
    public boolean requesterLeft(ReviewJob job) {
        return requesters
                .requesterOf(job.getWorkspaceId(), job.getReviewId())
                .filter(requester -> !requester.current())
                .isPresent();
    }

    private boolean erased(PrivateReviewRequesters.Requester requester) {
        return requester.accountId() == null
                || removals.removedAccounts(Set.of(requester.accountId())).contains(requester.accountId());
    }

    public boolean permitsReview(ReviewJob job) {
        return !isJobSuppressed(job) && permitsPeopleAndSources(job, assignments.load(job));
    }

    public boolean permitsReview(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return !isJobSuppressed(job) && permitsPeopleAndSources(job, assigned);
    }

    private boolean permitsPeopleAndSources(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return !suppressed(job.getWorkspaceId(), assigned)
                && permitsAi(people(assigned))
                && permitsRequester(requesters.requesterOf(job.getWorkspaceId(), job.getReviewId()));
    }

    /** No AI, an erasure and a membership that ended each stop a private review; any other review has no requester. */
    private boolean permitsRequester(Optional<PrivateReviewRequesters.Requester> asked) {
        return asked.isEmpty()
                || asked.filter(requester -> requester.current()
                                && !erased(requester)
                                && permitsAi(Collections.singletonList(requester.accountId())))
                        .isPresent();
    }

    /** Whether a model call of the job may use {@code model}; it reads the job's call fields, never its capture. */
    public boolean allows(ReviewJobRepository.ReviewJobCall job, ModelTarget model) {
        if (removals.held(Removals.Held.REVIEW_JOB, Set.of(job.id())).contains(job.id())) return false;
        var loaded = assignments.load(job.workspaceId(), job.reviewId(), job.input());
        var people = people(loaded);
        var requester = requesters.requesterOf(job.workspaceId(), job.reviewId());
        return !suppressed(job.workspaceId(), loaded)
                && permitsAi(people)
                && permitsRequester(requester)
                && ReviewModelScope.of(accountOf(requester), people).allows(routing, job.workspaceId(), model);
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
        var developers = loaded.stream()
                .map(ReviewAssignmentSnapshot::developerId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!removals.removedAccounts(developers).isEmpty()) return ReviewJobCancellationReason.PERSON_DATA_ERASED;
        ReviewJobCancellationReason cause = null;
        for (var assignment : loaded) {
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
        if (accountId != null && removals.removedAccounts(Set.of(accountId)).contains(accountId)) return false;
        if (accountId != null && !preferences.forDeveloper(accountId).permitsAi()) return false;
        try {
            var requester = requesters.requesterOf(job.getWorkspaceId(), job.getReviewId());
            return permitsRequester(requester)
                    && ReviewModelScope.of(accountOf(requester), Collections.singletonList(accountId))
                            .allows(
                                    routing,
                                    job.getWorkspaceId(),
                                    models.read(job.getConfigSnapshot()).target());
        } catch (IllegalArgumentException | IllegalStateException | JacksonException invalid) {
            return false;
        }
    }

    private ReviewModelScope scope(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return ReviewModelScope.of(
                accountOf(requesters.requesterOf(job.getWorkspaceId(), job.getReviewId())), people(assigned));
    }

    private static @Nullable Long accountOf(Optional<PrivateReviewRequesters.Requester> requester) {
        return requester.map(PrivateReviewRequesters.Requester::accountId).orElse(null);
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
