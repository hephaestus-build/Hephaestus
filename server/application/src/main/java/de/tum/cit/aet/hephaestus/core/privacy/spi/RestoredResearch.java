package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reapplies, after a database restore, the research disclosure facts that the journal recorded. Recovery reserves the days of a missing release without creating a disclosure or a journal fact. The restore never loses a release:
 * a release without a restored disclosure is counted, and the operator takes its dataset to the research steward.
 */
public interface RestoredResearch {

    /** Returns true for an existing receipt. Otherwise reserves the days that the release could have covered. */
    boolean restoreRelease(UUID datasetId, long workspaceId, Instant releasedAt);

    /**
     * Records that the removal of the subject's row is owed, when the row exists and no reason stands yet. An erased
     * account also drops the row's link.
     */
    void removalOwedAgain(UUID datasetId, String rowKey, String reason, Instant requiredAt);

    /** Records the operator's attestation again for each key whose removal is owed and not yet recorded. */
    void removalRecordedAgain(UUID datasetId, List<String> rowKeys, Instant removedAt);

    /** Closes the dataset when it is open and deletes its subject mapping rows. */
    void mappingErasedAgain(UUID datasetId, String closure, Instant closedAt);
}
