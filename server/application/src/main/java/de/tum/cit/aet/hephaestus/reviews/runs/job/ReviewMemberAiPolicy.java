package de.tum.cit.aet.hephaestus.reviews.runs.job;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.JobPreparationException;
import java.io.Serial;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * No account whose work enters an invocation may be erased or have chosen No AI, and the frozen route must be one that
 * {@link ReviewModelScope} permits. The member who asked for a board review is such an account too, although no
 * result names them.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// The claim reads this policy inside its own transaction and fails a job whose frozen inputs are unavailable. Marking
// that transaction rollback-only for the exception would undo the failure, so the job would be claimed again forever.
@Transactional(readOnly = true, noRollbackFor = JobPreparationException.class)
@NamedInterface(name = "jobs", propagate = false)
public class ReviewMemberAiPolicy {
    private final RunModelRoutes routing;
    private final MemberAiPreferences preferences;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final SharedWorkAiCheck sharedWorkAi;
    private final BoardReviewRequesters requesters;

    /**
     * The model route that a run asks for; none when the board review switch, a removal or the choice of a person whose
     * work it reads keeps it from every model. The run itself limits the route to the models of the requester
     * ({@link #modelsOfRequester}).
     *
     * @param people whose work the questions are about; empty when they are about nobody in particular
     */
    public Optional<ModelRoute> route(long workspaceId, UUID reviewId, Collection<Long> people, ItemRef item) {
        if (!permitsSharedWork(workspaceId, reviewId) || suppressionCause(people, item) != null)
            return Optional.empty();
        var developers = people.isEmpty() ? Collections.<@Nullable Long>singletonList(null) : List.copyOf(people);
        return permitsAi(developers)
                ? ReviewModelScope.of(null, developers).route(routing, workspaceId)
                : Optional.empty();
    }

    /** Whether the board review switch lets a model read this review's work, read in the caller's transaction. */
    public boolean permitsSharedWork(long workspaceId, UUID reviewId) {
        try {
            return sharedWorkAi.permits(workspaceId, reviewId);
        } catch (RuntimeException failure) {
            throw new BoardSwitchUnreadable(failure);
        }
    }

    /** The board review switch could not be read: no answer, so the work waits and records no reason of the switch. */
    public static final class BoardSwitchUnreadable extends RuntimeException implements TransientFailure {
        @Serial
        private static final long serialVersionUID = 1L;

        public BoardSwitchUnreadable(Throwable cause) {
            super("The board review switch could not be read", cause);
        }
    }

    /**
     * Why the claim cancels the job before it reads any work: an assigned developer or a source names a restricted
     * person, or no owner attributes a source's kind, so nobody can prove that it names none. Null while neither holds.
     */
    public @Nullable ReviewJobCancellationReason suppressed(
            long workspaceId, UUID reviewId, Collection<Long> people, ItemRef item) {
        var requester = requesters.requesterOf(workspaceId, reviewId).orElse(null);
        // The account goes from the review when the person's data is removed.
        if (requester != null && erased(requester)) return ReviewJobCancellationReason.PERSON_DATA_ERASED;
        return suppressionCause(people, item);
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

    /** Whether no person whose work the review reads, and not the member who asked for a board review, chose No AI. */
    public boolean permitsAi(long workspaceId, UUID reviewId, Collection<Long> people) {
        return permitsAi(people) && permitsRequester(requesters.requesterOf(workspaceId, reviewId));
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

    /** No AI, an erasure and a membership that ended each stop a board review; any other review has no requester. */
    private boolean permitsRequester(Optional<BoardReviewRequesters.Requester> asked) {
        return asked.isEmpty()
                || asked.filter(requester -> requester.current()
                                && !erased(requester)
                                && permitsAi(Collections.singletonList(requester.accountId())))
                        .isPresent();
    }

    /** A restriction of a person wins over a source that nobody attributes, because it is the stronger cause. */
    private @Nullable ReviewJobCancellationReason suppressionCause(Collection<Long> people, ItemRef item) {
        if (!removals.removedAccounts(Set.copyOf(people)).isEmpty())
            return ReviewJobCancellationReason.PERSON_DATA_ERASED;
        return switch (sourceSuppressions.cause(item)) {
            case NONE -> null;
            case PERSON_RESTRICTED -> ReviewJobCancellationReason.PERSON_DATA_ERASED;
            case ATTRIBUTION_UNKNOWN -> ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN;
        };
    }

    private boolean permitsAi(Collection<? extends @Nullable Long> people) {
        return people.stream()
                .allMatch(person ->
                        person == null || preferences.forDeveloper(person).permitsAi());
    }

    private static @Nullable Long accountOf(Optional<BoardReviewRequesters.Requester> requester) {
        return requester.map(BoardReviewRequesters.Requester::accountId).orElse(null);
    }
}
