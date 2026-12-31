package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The erasure recovery manifest, version 6: a header and the privacy facts that followed the recovery point. A fact
 * has the shape of a journal object, so the operator copies its kind, entry ID and references from the
 * {@code privacy.journal.recorded} log event.
 *
 * @param noLaterFacts the operator's statement that no privacy fact followed the recovery point; true exactly when
 *     {@code facts} is empty
 * @param administratorAccountId the administrator who decides on external copies; required when a person fact replays
 */
record PrivacyJournalManifest(
        int version,
        Instant restorePoint,
        boolean noLaterFacts,
        @Nullable Long administratorAccountId,
        List<Fact> facts) {

    static final int VERSION = 6;

    /**
     * @param entryId the journal entry ID; a hand fact may leave it out, and recovery then names it from its kind and
     *     references, so a restart names the same fact
     * @param recordedAt when the journal recorded the fact; a hand fact may leave it out
     * @param idMarks the highest ID of each journal-named sequence when the journal recorded the fact, by sequence, from
     *     the event's {@code privacy.journal.id.marks}; a hand fact or a fact of an earlier release has none
     */
    record Fact(
            @Nullable UUID entryId,
            PrivacyJournalKind kind,
            JsonNode refs,
            @Nullable Instant recordedAt,
            @Nullable Map<String, Long> idMarks) {}
}
