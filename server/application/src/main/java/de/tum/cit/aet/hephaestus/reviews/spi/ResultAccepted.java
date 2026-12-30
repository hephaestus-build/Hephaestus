package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/**
 * The immutable result id identifies this revision. Consumption requires a fresh access check.
 *
 * @param accountId who gets the feedback: the person whom the result is about, or the person who asked for a review of a
 *     team board
 */
public record ResultAccepted(long workspaceId, UUID reviewId, UUID resultId, long accountId) {}
