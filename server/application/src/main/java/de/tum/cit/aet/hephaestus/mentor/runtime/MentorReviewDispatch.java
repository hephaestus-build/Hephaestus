package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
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
 * <p>A prompt holds what its session read in memory from the read until the send, so the fence also rechecks it for
 * that session: a person's or a work place's handoff and the work's public history
 * ({@link WorkPlaceCompositions#vouches}), or the person's own results and history
 * ({@link PracticePageCompositions#vouches}), which need no handoff. A removed handoff, or a person erased after the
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
    private final PracticePageCompositions pages;
    private final OnWorkFeedback onWork;
    private final PersonDataCopyFence copies;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MentorTeamAttempts teams;

    @Override
    public Admission send(
            UUID attemptId, long leaseEpoch, FrozenRoute route, ReviewModelCalls.Session session, Runnable send) {
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                // Whose attempt it is never changes, so this read needs no fence: each fence below checks the lease.
                var source =
                        sources.source(attemptId, leaseEpoch, clock.instant()).orElse(null);
                if (source == null || source.getReviewId() == null) return Admission.ENDED;
                boolean current = switch (OwnerKind.valueOf(source.getOwnerKind())) {
                    case PERSONAL -> {
                        copies.holdForCapture();
                        yield admits(personal(source, attemptId, leaseEpoch, route), session, source.getAccountId());
                    }
                    case WORK_PLACE -> {
                        copies.holdForCapture();
                        // A work place has no person, so no practice page.
                        yield session == ReviewModelCalls.Session.WORK_PLACE
                                && admits(workPlace(source, attemptId, leaseEpoch, route), session, null);
                    }
                    case TEAM -> teamCurrent(source, attemptId, leaseEpoch, route, session);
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
            MentorCallSourceRepository.Row source, UUID attemptId, long leaseEpoch, FrozenRoute route) {
        @Nullable Long account = source.getAccountId();
        @Nullable Long workspace = source.getWorkspaceId();
        if (account == null
                || workspace == null
                || !runtime.currentReview(
                        account,
                        attemptId,
                        leaseEpoch,
                        FrozenRoute.workspace(workspace, route.catalog(), route.modelId(), route.connectionId())))
            return null;
        long owner = account;
        return runtime.requestOf(owner, attemptId)
                .flatMap(request -> reviews.sealedOf(owner, request))
                .flatMap(ReviewKindRules::ref)
                .orElse(null);
    }

    /** A work place's review, bound to the work place alone: no person's row is read. */
    private @Nullable SealedReviewRef workPlace(
            MentorCallSourceRepository.Row source, UUID attemptId, long leaseEpoch, FrozenRoute route) {
        @Nullable Long workspace = source.getWorkspaceId();
        @Nullable Long place = source.getWorkPlaceId();
        if (workspace == null || place == null) return null;
        return places.current(
                        new ReviewScope.WorkPlace(workspace, place),
                        attemptId,
                        leaseEpoch,
                        route.catalog(),
                        route.modelId(),
                        route.connectionId())
                .orElse(null);
    }

    /** Whether the review still takes this call: a newer review did not supersede it, and what it read still holds. */
    private boolean admits(@Nullable SealedReviewRef review, ReviewModelCalls.Session session, @Nullable Long account) {
        return review != null
                && !onWork.superseded(review.workspaceId(), review.reviewId())
                && switch (session) {
                    case WORK_PLACE -> workPlaces.vouches(review);
                    case PRACTICE_PAGE -> account != null && pages.maySend(review, account);
                    case TEAM -> false;
                };
    }

    /**
     * A team's packet holds no work-place handoff and a newer review supersedes no team post, so the attempt's own
     * fence is the whole check. It takes the workspace row before the copy fence. A team has one session.
     */
    private boolean teamCurrent(
            MentorCallSourceRepository.Row source,
            UUID attemptId,
            long leaseEpoch,
            FrozenRoute route,
            ReviewModelCalls.Session session) {
        @Nullable Long workspace = source.getWorkspaceId();
        @Nullable UUID team = source.getTeamId();
        return session == ReviewModelCalls.Session.TEAM
                && workspace != null
                && team != null
                && teams.currentReview(
                        new ReviewScope.Team(workspace, team),
                        attemptId,
                        leaseEpoch,
                        route.catalog(),
                        route.modelId(),
                        route.connectionId());
    }
}
