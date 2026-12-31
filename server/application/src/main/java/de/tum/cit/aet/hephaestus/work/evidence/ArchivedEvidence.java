package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Evidence that the stopped history conversion can verify in the same migration session. */
public interface ArchivedEvidence {
    /** The receipt survives file expiry so a later withdrawal can still find the affected results. */
    Optional<Receipt> receipt(long workspace, UUID review, UUID copy);

    record Receipt(Instant expiresAt, boolean ready) {}

    /** Only the retained payload of this attempt. Each value is the stored PostgreSQL JSON text. */
    Optional<Trace> trace(long workspace, UUID review, UUID job, UUID copy);

    record Trace(
            Instant expiresAt,
            Map<UUID, String> steps,
            @Nullable String output,
            @Nullable String capture) {
        public Trace {
            steps = Map.copyOf(steps);
        }
    }
}
