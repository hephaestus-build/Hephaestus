package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a workspace's monitor of a repository proved recently about who reads it: that it is public, or which readers the
 * provider listed ({@link PublicRepositoryVisibility} holds how recent).
 */
public interface RepositoryVisibilityConfirmations {
    /** The monitors that can reach their repository on the provider. */
    List<AvailableMonitor> availableMonitors(long workspaceId);

    /**
     * Those of these monitors whose current listing of readers names every one of {@code readers}. A listing counts
     * while its proof stands and is as recent as a public confirmation must be. It names people by the provider's own
     * user id, also people whom the mirror does not store.
     *
     * @param monitors the ids of monitors of this workspace
     * @param readers the provider's ids of the users
     */
    Set<Long> listingEveryReader(
            long workspaceId, long providerId, Collection<Long> monitors, Collection<Long> readers);

    /**
     * @param id the id of the monitor
     * @param nativeId the provider's id of the repository
     * @param confirmedPublic whether the monitor confirmed the repository public recently
     */
    record AvailableMonitor(
            long id,
            long nativeId,
            boolean confirmedPublic,
            long connectionId,
            long generation,
            @Nullable Instant publicAt,
            @Nullable Instant readersAt,
            boolean featureLevelsRequired) {}
}
