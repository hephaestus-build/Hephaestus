package de.tum.cit.aet.hephaestus.reviews.agent.job;

import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** A composition attempt of a review ended and its end committed; what the review kept for it can be released. */
@NamedInterface(name = "jobs", propagate = false)
public record CompositionAttemptEnded(long workspaceId, UUID jobId) {}
