package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reapplies, after a database restore, the research disclosure facts that the journal recorded. A dataset or a subject
 * that the restore lacks changes nothing, and no step writes a new journal fact. The restore never loses a release:
 * a release without a restored disclosure is counted, and the operator takes its dataset to the research steward.
 */
public interface RestoredResearch {

    /** Whether the restore holds the disclosure of the dataset. */
    boolean holdsDisclosure(UUID datasetId);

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
