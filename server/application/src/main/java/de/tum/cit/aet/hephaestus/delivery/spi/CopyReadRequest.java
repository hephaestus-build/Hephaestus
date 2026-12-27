package de.tum.cit.aet.hephaestus.delivery.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Provider references come from workspace-owned receipts, never from the composer. */
public record CopyReadRequest(
        UUID copyId,
        String externalRef,
        @Nullable String threadRef,
        String writeMarker,
        @Nullable CommentAnchor anchor) {
    public CopyReadRequest {
        if (externalRef.isBlank() || writeMarker.isBlank())
            throw new IllegalArgumentException("A copy read needs its recorded reference and marker");
    }
}
