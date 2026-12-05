package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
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
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class MentorReviewDispatch implements MentorDispatchFence {
    private final MentorCallSourceRepository sources;
    private final MentorAttempts runtime;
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
                send.run();
                return Admission.SENT;
            }));
        } catch (PessimisticLockingFailureException busy) {
            return Admission.BUSY;
        }
    }
}
