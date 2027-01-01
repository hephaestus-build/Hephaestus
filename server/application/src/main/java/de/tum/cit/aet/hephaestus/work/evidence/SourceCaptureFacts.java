package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What is true of this capture and could not be known before it ran.
 *
 * A missing timestamp means that the reader could not establish it.
 */
public record SourceCaptureFacts(
        Instant capturedAt,
        @Nullable Instant sourceEffectiveAt,
        @Nullable Instant observedAt,
        @Nullable String immutableIdentity) {
    public SourceCaptureFacts {
        Objects.requireNonNull(capturedAt, "capturedAt");
        if (immutableIdentity != null && immutableIdentity.isBlank()) {
            throw new IllegalArgumentException("immutableIdentity must be null or non-blank");
        }
    }
}
