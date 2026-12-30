package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** The immutable result id identifies this revision. Consumption requires a fresh access check. */
public record ResultAccepted(long workspaceId, UUID reviewId, UUID resultId, long accountId) {}
