package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

record CheckPin(
        UUID checkId,
        UUID reviewId,
        long itemId,
        @Nullable String revision,
        @Nullable String baseVersion,
        @Nullable Long requestedBy,
        ReviewAudience audience) {
    PinnedSources.Access access(long workspaceId) {
        return new PinnedSources.Access(
                workspaceId,
                ReviewKind.ITEM.evidenceReader(audience, requestedBy),
                "review",
                reviewId.toString(),
                1,
                audience.name());
    }
}
