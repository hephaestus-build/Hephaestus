package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Checks the board's review lease and route in the transaction that admits a model call. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class MentorReviewDispatch implements MentorDispatchFence {
    private final MentorCallSourceRepository sources;
    private final TransactionTemplate transactions;
    private final MentorBoardAttempts boards;

    @Override
    public Admission send(
            UUID attemptId, long leaseEpoch, FrozenRoute route, ReviewModelCalls.Session session, Runnable send) {
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                // Whose attempt it is never changes, so this read needs no fence: each fence below checks the lease.
                var source = sources.source(attemptId, leaseEpoch).orElse(null);
                if (session != ReviewModelCalls.Session.BOARD
                        || source == null
                        || !boards.currentReview(
                                new ReviewScope.Board(source.getWorkspaceId(), source.getBoardId()),
                                attemptId,
                                leaseEpoch,
                                route.catalog(),
                                route.modelId(),
                                route.connectionId())) return Admission.ENDED;
                send.run();
                return Admission.SENT;
            }));
        } catch (PessimisticLockingFailureException busy) {
            return Admission.BUSY;
        }
    }
}
