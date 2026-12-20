package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reapplies the journal's research facts after a restore. Recovery reserves dates for a missing release
 * without creating a disclosure or a journal fact. The operator takes its dataset ID to the research steward.
 */
public interface RestoredResearch {

    /** Returns true for an existing receipt. Otherwise reserves the days that the release could have covered. */
    boolean restoreRelease(UUID datasetId, long workspaceId, @Nullable LocalDate first, LocalDate until);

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
