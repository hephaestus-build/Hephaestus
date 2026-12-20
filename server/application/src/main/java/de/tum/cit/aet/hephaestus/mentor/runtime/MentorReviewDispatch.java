package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The dispatch fence of a review attempt's model call, a person's, a work place's or a team's (RV3 § 4: 0, 1, 5, 6,
 * 7). The send runs inside the transaction that holds the copy fence and the locks of the owner's current-attempt
 * check: {@link MentorAttempts#current}, {@link MentorWorkPlaceAttempts#current} or
 * {@link MentorTeamAttempts#currentReview}. A conversation turn's send runs inside its scope fence in the same way, so
 * the call leaves only while the fence holds.
 *
 * <p>The proxy names the attempt by its id and lease epoch only ({@link MentorAttempts#currentReview},
 * {@link MentorWorkPlaceAttempts#current}).
 *
 * <p>A person's or a work place's prompt holds the work-place handoff and the work's public history in memory from its read until the send.
 * The fence also rechecks both ({@link WorkPlaceCompositions#vouches}): a removed handoff, or a person erased after the
 * read, ends the call before anything is sent. An erasure that starts later waits for the send at the copy fence and
 * then finds the job through the receipt, on which the read indexed every copy. A review that a newer review of the
 * same work superseded is never sent either (RV3 V6).
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class MentorReviewDispatch implements MentorDispatchFence {
    private final MentorCallSourceRepository sources;
    private final MentorAttempts runtime;
    private final MentorWorkPlaceAttempts places;
    private final MentorReviewRepository reviews;
    private final WorkPlaceCompositions workPlaces;
    private final OnWorkFeedback onWork;
    private final PersonDataCopyFence copies;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MentorTeamAttempts teams;

    @Override
    public Admission send(
            UUID attemptId, long leaseEpoch, ModelCatalog catalog, long modelId, long connectionId, Runnable send) {
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                // Whose attempt it is never changes, so this read needs no fence: each fence below checks the lease.
                var source =
                        sources.source(attemptId, leaseEpoch, clock.instant()).orElse(null);
                if (source == null || source.getReviewId() == null) return Admission.ENDED;
                boolean current = switch (OwnerKind.valueOf(source.getOwnerKind())) {
                    case PERSONAL -> {
                        copies.holdForCapture();
                        yield admits(personal(source, attemptId, leaseEpoch, catalog, modelId, connectionId));
                    }
                    case WORK_PLACE -> {
                        copies.holdForCapture();
                        yield admits(workPlace(source, attemptId, leaseEpoch, catalog, modelId, connectionId));
                    }
                    case TEAM -> teamCurrent(source, attemptId, leaseEpoch, catalog, modelId, connectionId);
                };
                if (!current) return Admission.ENDED;
                send.run();
                return Admission.SENT;
            }));
        } catch (PessimisticLockingFailureException busy) {
            return Admission.BUSY;
        }
    }

    /** A person's review: the account's fence and the attempt's lease on its route, then the request's review. */
    private @Nullable SealedReviewRef personal(
            MentorCallSourceRepository.Row source,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        @Nullable Long account = source.getAccountId();
        @Nullable Long workspace = source.getWorkspaceId();
        if (account == null
                || workspace == null
                || !runtime.currentReview(
                        account,
                        attemptId,
                        leaseEpoch,
                        FrozenRoute.workspace(workspace, catalog, modelId, connectionId))) return null;
        long owner = account;
        return runtime.requestOf(owner, attemptId)
                .flatMap(request -> reviews.sealedOf(owner, request))
                .flatMap(ReviewKindRules::ref)
                .orElse(null);
    }

    /** A work place's review, bound to the work place alone: no person's row is read. */
    private @Nullable SealedReviewRef workPlace(
            MentorCallSourceRepository.Row source,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        @Nullable Long workspace = source.getWorkspaceId();
        @Nullable Long place = source.getWorkPlaceId();
        if (workspace == null || place == null) return null;
        return places.current(
                        new ReviewScope.WorkPlace(workspace, place),
                        attemptId,
                        leaseEpoch,
                        catalog,
                        modelId,
                        connectionId)
                .orElse(null);
    }

    /** Whether the review still takes this call: a newer review did not supersede it, and its handoff still holds. */
    private boolean admits(@Nullable SealedReviewRef review) {
        return review != null
                && !onWork.superseded(review.workspaceId(), review.reviewId())
                && workPlaces.vouches(review);
    }

    /**
     * A team's packet holds no work-place handoff and a newer review supersedes no team post, so the attempt's own
     * fence is the whole check. It takes the workspace row before the copy fence.
     */
    private boolean teamCurrent(
            MentorCallSourceRepository.Row source,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        @Nullable Long workspace = source.getWorkspaceId();
        @Nullable UUID team = source.getTeamId();
        return workspace != null
                && team != null
                && teams.currentReview(
                        new ReviewScope.Team(workspace, team), attemptId, leaseEpoch, catalog, modelId, connectionId);
    }
}
