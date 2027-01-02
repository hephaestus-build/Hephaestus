package de.tum.cit.aet.hephaestus.accounts.privacy;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** The object copied into the recovery directory, under the configured prefix and the UTC recording date. */
record PrivacyJournalObject(
        int version,
        UUID entryId,
        long organizationId,
        PrivacyJournalKind kind,
        JsonNode refs,
        Instant recordedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable JsonNode idMarks) {

    PrivacyJournalObject(
            UUID entryId,
            long organizationId,
            PrivacyJournalKind kind,
            JsonNode refs,
            Instant recordedAt,
            @Nullable JsonNode idMarks) {
        this(PrivacyJournalManifest.VERSION, entryId, organizationId, kind, refs, recordedAt, idMarks);
    }

    String relativeKey() {
        return recordedAt.atOffset(ZoneOffset.UTC).toLocalDate() + "/" + entryId + ".json";
    }
}
