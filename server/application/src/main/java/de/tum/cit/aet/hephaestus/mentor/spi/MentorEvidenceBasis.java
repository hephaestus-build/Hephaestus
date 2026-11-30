package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * Whether an answer's evidence basis is still current for its audience and scope. Database only, in the caller's
 * transaction; it projects no text. It takes the guard locks that the writers of its source revisions take, and holds
 * them until the caller's transaction ends: a snapshot read proves nothing at the write. An unwired basis denies.
 */
public interface MentorEvidenceBasis {
    boolean isCurrent(BasisRef basis, Audience audience, ScopeStamp scope, ProviderObservation observed);

    /**
     * At an answer's commit: whether {@code basis} was finalized for this attempt at this lease epoch, with the asker
     * observation stored for that epoch, and is still current for the audience and scope. It reads the stored
     * observation itself, {@code FOR SHARE}, in the caller's transaction. A missing, stale or other attempt's proof
     * denies, and so does a basis store that does not implement it. It first tries the conversation context fence of the
     * basis's workspace in share mode, without waiting, so an eraser that selected its rows waits for no answer that
     * cites them. A busy fence throws a retryable locking failure, which rolls the commit back for a retry.
     */
    default boolean isCurrentForAttempt(
            BasisRef basis, Audience audience, ScopeStamp scope, UUID attemptId, long leaseEpoch) {
        return false;
    }
}
