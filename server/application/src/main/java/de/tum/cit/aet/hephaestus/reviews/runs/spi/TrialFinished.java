package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.UUID;

/** A private experiment ended. Only its requester may open it. */
public record TrialFinished(
        long workspaceId,
        long accountId,
        UUID reviewId,
        @ContentFree String workflow) {}
