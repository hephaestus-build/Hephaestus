package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** One row that an attempt read: its kind, id, revision and read time. It holds no text. */
public record BasisEdgeRef(
        BasisKind kind, String refId, @Nullable String refRevision, Instant refAt) {
    @Override
    public String toString() {
        return "BasisEdgeRef[kind=" + kind + "]";
    }
}
