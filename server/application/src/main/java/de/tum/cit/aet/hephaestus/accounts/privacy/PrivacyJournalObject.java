package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The object copied into the recovery directory, under the configured prefix and the UTC recording date. */
record PrivacyJournalObject(
        int version, UUID entryId, long organizationId, PrivacyJournalKind kind, JsonNode refs, Instant recordedAt) {

    PrivacyJournalObject(
            UUID entryId, long organizationId, PrivacyJournalKind kind, JsonNode refs, Instant recordedAt) {
        this(PrivacyJournalManifest.VERSION, entryId, organizationId, kind, refs, recordedAt);
    }

    String relativeKey() {
        return recordedAt.atOffset(ZoneOffset.UTC).toLocalDate() + "/" + entryId + ".json";
    }
}
