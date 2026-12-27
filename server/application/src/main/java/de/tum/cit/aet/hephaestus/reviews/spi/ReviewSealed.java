package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/**
 * An item review has sealed its observations and withholdings. The item review has one job across retries; {@code
 * jobId} is the job that sealed it. For a team review, a listener can open the team discussion
 * in the same transaction.
 */
public record ReviewSealed(UUID reviewId, long workspaceId, UUID jobId) {}
