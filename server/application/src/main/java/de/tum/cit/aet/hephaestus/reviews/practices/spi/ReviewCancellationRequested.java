package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

/**
 * A review ended, or asked to end, before its jobs did: their queued or running jobs end too. {@code reason} is
 * {@link ReviewStopReason#REPLACED} when a newer occasion of the work replaced a queued review before its claim, and
 * {@link ReviewStopReason#CANCELLED} when a person cancelled it.
 */
public record ReviewCancellationRequested(UUID reviewId, long workspaceId, ReviewStopReason reason) {}
