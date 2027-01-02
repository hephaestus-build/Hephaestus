package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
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
