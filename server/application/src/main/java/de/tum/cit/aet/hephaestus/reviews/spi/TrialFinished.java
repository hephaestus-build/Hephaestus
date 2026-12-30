package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** A private experiment ended. Only its requester may open it. */
public record TrialFinished(long workspaceId, long accountId, UUID reviewId, String workflow) {}
