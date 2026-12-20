package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The local mirror's identity of the provider work on which feedback can leave copies. */
public interface WorkRestoreTarget {
    Optional<Target> restoreTarget(long workspaceId, long itemId);

    /** A review shares the target, item and author of its pull request. */
    record Target(
            String providerTarget,
            long itemId,
            @Nullable Long authorActorId,
            @Nullable Instant targetCreatedAt) {}
}
