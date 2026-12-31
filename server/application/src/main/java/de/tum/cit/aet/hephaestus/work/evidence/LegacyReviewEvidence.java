package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Reviews supplies its stopped rows through this port before retiring the old jobs. */
public interface LegacyReviewEvidence {
    boolean readableOn(Connection session);

    List<Copy> copies(long workspace);

    record Copy(
            UUID id,
            @Nullable UUID job,
            @Nullable UUID review,
            Instant created,
            String state,
            long item,
            @Nullable String revision,
            long requester,
            boolean board,
            JsonNode receipt) {
        public boolean calibration() {
            return job == null;
        }
    }

    Owners owners(long workspace, Copy copy);

    record Owners(List<Long> accounts, List<PersonCopyIdentity> writers, List<Origin> copied) {}

    record Origin(
            long item, @Nullable String revision, @Nullable Long requester, boolean board) {}

    List<Input> files(long workspace, Copy copy, int limit);

    record Input(String path, String sha256, String permissions, ByteBuffer content) {}

    Optional<ArchivedEvidence.Trace> trace(long workspace, Copy copy, int limit);

    Orphans orphans(long workspace);

    record Orphans(long files, long results, long steps) {}
}
