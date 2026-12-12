package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.List;
import java.util.UUID;

/**
 * The owner's records that a personal turn reads into its packet's commitments section. The implementation records an
 * edge for each item through {@link AttemptBasisWrites} in the same transaction, and the runtime drops an item that has
 * no edge.
 */
public interface PersonalCommitments {
    /**
     * MANDATORY: in the attempt's prepare transaction, under the owner's account guard. Goals first, then corrections,
     * then help settings, then preferences; {@code []} when none.
     */
    List<CommitmentItem> forTurn(long accountId, UUID attemptId);
}
