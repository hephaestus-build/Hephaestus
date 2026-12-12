package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The dispatch fence of a personal review attempt's model call (RV3 § 4: 0, 1, 5, 6, 7). The send runs inside the
 * transaction that holds the copy fence and {@link MentorAttempts#current}'s locks, as a conversation turn's send runs
 * inside its scope fence, so the call leaves only while the fence holds.
 *
 * <p>The proxy names the attempt by its id and lease epoch only ({@link MentorAttempts#currentReview}).
 *
 * <p>The prompt holds the work-place handoff and the work's public history in memory from its read until the send.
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
    private final MentorReviewRepository reviews;
    private final WorkPlaceCompositions workPlaces;
    private final OnWorkFeedback onWork;
    private final PersonDataCopyFence copies;
    private final TransactionTemplate transactions;

    @Override
    public Admission send(UUID attemptId, long leaseEpoch, long modelId, long connectionId, Runnable send) {
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                copies.holdForCapture();
                var source = sources.source(attemptId, leaseEpoch).orElse(null);
                @Nullable Long account = source == null ? null : source.getAccountId();
                @Nullable Long workspace = source == null ? null : source.getWorkspaceId();
                if (source == null
                        || OwnerKind.valueOf(source.getOwnerKind()) != OwnerKind.PERSONAL
                        || account == null
                        || workspace == null
                        || source.getReviewId() == null) return Admission.ENDED;
                if (!runtime.currentReview(account, attemptId, leaseEpoch, modelId, connectionId, workspace))
                    return Admission.ENDED;
                long owner = account;
                @Nullable
                SealedReviewRef review = runtime.requestOf(owner, attemptId)
                        .flatMap(request -> reviews.sealedOf(owner, request))
                        .flatMap(ReviewKindRules::ref)
                        .orElse(null);
                if (review == null
                        || onWork.superseded(review.workspaceId(), review.reviewId())
                        || !workPlaces.vouches(review)) return Admission.ENDED;
                send.run();
                return Admission.SENT;
            }));
        } catch (PessimisticLockingFailureException busy) {
            return Admission.BUSY;
        }
    }
}
