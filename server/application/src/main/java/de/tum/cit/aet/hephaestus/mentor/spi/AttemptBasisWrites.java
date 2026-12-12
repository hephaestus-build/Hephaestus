package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.List;
import java.util.UUID;

/**
 * Records what a personal attempt read, in the reader's transaction, before any bytes leave. The runtime assigns each
 * edge its ordinal. A packet takes in only an item whose edge this transaction recorded.
 */
public interface AttemptBasisWrites {
    /**
     * MANDATORY: in the attempt's prepare transaction.
     *
     * @throws IllegalStateException when the attempt is not this account's live personal attempt, or a claim fenced it
     */
    void record(long accountId, UUID attemptId, List<BasisEdgeRef> edges);
}
