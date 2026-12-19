package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

public interface ReviewAttemptGuard {
    void requireOwner(long workspaceId, UUID jobId, int attempt);
}
