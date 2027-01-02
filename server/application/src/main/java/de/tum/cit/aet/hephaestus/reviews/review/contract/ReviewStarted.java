package de.tum.cit.aet.hephaestus.reviews.review.contract;

import java.util.UUID;

/**
 * A review of an item has its runs. It is published once, inside the transaction that stores them, and never for a test
 * of a practice.
 */
public record ReviewStarted(long workspaceId, long itemId, UUID reviewId) {}
