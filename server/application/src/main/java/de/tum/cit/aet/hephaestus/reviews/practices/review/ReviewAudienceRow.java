package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The columns that say who reads a review and why it runs. They never change, so a seal reads them before any lock, and
 * as a projection: an entity loaded then would stay in the seal's persistence context, older than the locked row.
 */
public record ReviewAudienceRow(
        long itemId,
        ReviewKind kind,
        ReviewOrigin origin,
        @Nullable ReviewAudience audience,
        @Nullable UUID audienceTeamId) {}
