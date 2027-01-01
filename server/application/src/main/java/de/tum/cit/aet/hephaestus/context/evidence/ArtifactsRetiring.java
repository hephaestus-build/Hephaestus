package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.List;
import java.util.UUID;

/**
 * Synchronous, in the workspace transaction. Lock the named reviews in database order before the artifacts.
 * An initial assignment can still be attaching the manifest, so even a review without a link needs a lock.
 */
public record ArtifactsRetiring(long workspaceId, List<Link> links, Reason reason) {
    public ArtifactsRetiring {
        links = List.copyOf(links);
    }

    public record Link(UUID reviewId, UUID manifestId, boolean historical) {
        public Link(UUID reviewId, UUID manifestId) {
            this(reviewId, manifestId, false);
        }
    }

    public enum Reason {
        EXPIRED,
        WITHDRAWN,
        PURGED
    }
}
