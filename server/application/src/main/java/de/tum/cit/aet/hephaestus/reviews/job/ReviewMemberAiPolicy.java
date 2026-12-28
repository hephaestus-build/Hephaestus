package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiModelScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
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
import tools.jackson.databind.JsonNode;

/**
 * No account whose work enters an invocation may be erased or have chosen No AI, and the frozen route must be one that
 * {@link ReviewModelScope} permits. The member who asked for a board review is such an account too, although no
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
    private final SharedWorkAiCheck sharedWorkAi;
    private final BoardReviewRequesters requesters;

    /** The model route of the job; none for a review that its members or the board review switch keep from every model. */
    public Optional<ModelRoute> route(ReviewJob job) {
        if (!permitsReview(job) || !permitsSharedWork(job.getWorkspaceId(), job.getReviewId())) return Optional.empty();
        return scope(job, assignments.load(job)).route(routing, job.getWorkspaceId());
    }

    public Optional<ModelRoute> route(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        if (!permitsReview(job, assigned) || !permitsSharedWork(job.getWorkspaceId(), job.getReviewId()))
            return Optional.empty();
        return scope(job, assigned).route(routing, job.getWorkspaceId());
    }

    /**
     * As {@link #route(ReviewJob)}, for the assignments that a scan selects next. It throws
     * {@link SourceAttributionUnknown} when no owner attributes the kind of a selected source, so that the scan records
     * that cause and not an unavailable model.
     */
    public Optional<ModelRoute> route(long workspaceId, UUID reviewId, List<ReviewAssignmentId> selected) {
        if (!permitsSharedWork(workspaceId, reviewId)) return Optional.empty();
        var pinned = assignments.load(
                workspaceId, reviewId, new ReviewJobInput(selected.getFirst().itemId(), selected));
        var cause = suppressionCause(workspaceId, pinned);
        if (cause == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN) throw new SourceAttributionUnknown();
        if (cause != null) return Optional.empty();
        // A scan is never a board review, so it has no requester whose choice decides.
        var people = people(pinned);
        return permitsAi(people) ? ReviewModelScope.of(null, people).route(routing, workspaceId) : Optional.empty();
    }

    /**
     * Whether the workspace has a ready review model, and the AI choice of a person of the job keeps every one from it.
     * An empty {@link #route(ReviewJob, List)} that this does not explain has no ready model behind it, or a person
     * under erasure. A board review switch that refuses the work is no cause here: the claim checks that rule earlier.
     */
    public boolean choiceExcludesEveryReadyModel(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return scope(job, assigned).choiceExcludesEveryReadyModel(routing, job.getWorkspaceId());
    }

    /**
     * Whether the board review switch keeps the review from every model ({@link SharedWorkAiCheck}), read in a transaction of its
     * own. A read that fails throws, and only its own transaction rolls back: the caller can still put its work back
     * without recording a reason of the board.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean refusesBoardReview(long workspaceId, UUID reviewId) {
        return !permitsSharedWork(workspaceId, reviewId);
    }

    /** As {@link #refusesBoardReview}, the other way round and in the caller's transaction. */
    public boolean permitsSharedWork(long workspaceId, UUID reviewId) {
        try {
            return sharedWorkAi.permits(workspaceId, reviewId);
        } catch (RuntimeException failure) {
            throw new BoardSwitchUnreadable(failure);
        }
    }

    /** The board review switch could not be read: no answer, so the work waits and records no reason of the switch. */
    public static final class BoardSwitchUnreadable extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public BoardSwitchUnreadable(Throwable cause) {
            super("The board review switch could not be read", cause);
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
        return job.inputsErased() || isJobHeld(job.getId());
    }

    /** Whether a removal holds the job now: the newest answer, whatever the caller has read before. */
    public boolean isJobHeld(UUID jobId) {
        return removals.held(Removals.Held.REVIEW_JOB, Set.of(jobId)).contains(jobId);
    }

    /** As {@link #isJobHeld}, in the caller's transaction, which holds the copy fence. */
    public boolean isJobHeldInSnapshot(UUID jobId) {
        return removals.heldInSnapshot(Removals.Held.REVIEW_JOB, Set.of(jobId)).contains(jobId);
    }

    /**
     * Why the claim cancels the job before it reads any work: an assigned developer or a source names a restricted
     * person, or no owner attributes a source's kind, so nobody can prove that it names none. Null while neither holds.
     */
    public @Nullable ReviewJobCancellationReason suppressedAssignment(
            long workspaceId, UUID reviewId, List<ReviewAssignmentSnapshot> assigned) {
        var requester = requesters.requesterOf(workspaceId, reviewId).orElse(null);
        // The account goes from the review when the person's data is removed.
        if (requester != null && erased(requester)) return ReviewJobCancellationReason.PERSON_DATA_ERASED;
        return suppressionCause(workspaceId, assigned);
    }

    /**
     * Whether the member who asked for the job's board review is a current member no more. Their membership and
     * their AI choice are what lets a model read the copy that they sent. False for every other review.
     */
    public boolean requesterLeft(long workspaceId, UUID reviewId) {
        return requesters
                .requesterOf(workspaceId, reviewId)
                .filter(requester -> !requester.current())
                .isPresent();
    }

    private boolean erased(BoardReviewRequesters.Requester requester) {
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
                && permitsAi(job.getWorkspaceId(), job.getReviewId(), assigned);
    }

    /** Whether no person whose work the review reads, and not the member who asked for a board review, chose No AI. */
    public boolean permitsAi(long workspaceId, UUID reviewId, List<ReviewAssignmentSnapshot> assigned) {
        return permitsAi(people(assigned)) && permitsRequester(requesters.requesterOf(workspaceId, reviewId));
    }

    /**
     * The kinds of model that the member who asked for a board review allows for work of their own. Every kind for any
     * other review.
     */
    public Set<DataHandlingTier> modelsOfRequester(long workspaceId, UUID reviewId) {
        var requester = requesters.requesterOf(workspaceId, reviewId);
        if (requester.isEmpty()) return EnumSet.allOf(DataHandlingTier.class);
        Long account = accountOf(requester);
        return account == null
                ? Set.of()
                : AiModelScope.PERSON.models(preferences.forDeveloper(account).choice());
    }

    /**
     * The kinds of model that may stand in the place of the model that the job froze. The place for undeclared models
     * accepts every kind.
     */
    public Set<DataHandlingTier> modelsOfPlace(JsonNode configSnapshot) {
        var place = models.read(configSnapshot).tier();
        var kinds = EnumSet.allOf(DataHandlingTier.class);
        if (place != null && place != DataHandlingTier.UNDECLARED) kinds.removeIf(kind -> !kind.isWithin(place));
        return kinds;
    }

    /** No AI, an erasure and a membership that ended each stop a board review; any other review has no requester. */
    private boolean permitsRequester(Optional<BoardReviewRequesters.Requester> asked) {
        return asked.isEmpty()
                || asked.filter(requester -> requester.current()
                                && !erased(requester)
                                && permitsAi(Collections.singletonList(requester.accountId())))
                        .isPresent();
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
        // The practices of one job share their work, so each source is asked once.
        var items =
                loaded.stream().map(ReviewAssignmentSnapshot::item).distinct().toList();
        for (var item : items) {
            var source = item.sourceId();
            if (source == null) continue;
            switch (sourceSuppressions.cause(workspaceId, item.kind().value(), source)) {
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

    private static @Nullable Long accountOf(Optional<BoardReviewRequesters.Requester> requester) {
        return requester.map(BoardReviewRequesters.Requester::accountId).orElse(null);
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
