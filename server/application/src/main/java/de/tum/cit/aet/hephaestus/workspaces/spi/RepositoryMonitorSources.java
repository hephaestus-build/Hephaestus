package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Repository monitors by their own id, and the mirrored repositories they read. */
public interface RepositoryMonitorSources {
    /** How many monitors of every workspace read the mirrored repository. */
    long countForRepository(long repositoryId);

    /** Only projects with a provider id can receive a project hook. */
    Set<Long> monitoredNativeIds(long workspaceId);

    /** The names of the monitored projects with these provider ids, in order. */
    List<String> monitoredNames(long workspaceId, Set<Long> nativeIds);

    /** A monitor by the id that a read of its workspace returned. */
    Optional<RepositoryToMonitor> find(long monitorId);

    /** The id of the workspace's one monitor of the repository with this provider-stable id. */
    Optional<Long> monitorIdOf(long workspaceId, long nativeId);

    /** Whether the monitor still exists, as the database holds it now. */
    boolean exists(long monitorId);

    /** The workspaces whose monitor holds a proof that the provider's repository is public, in id order. */
    List<Long> workspacesWithPublicProof(long providerId, long nativeId);

    /** The mirrored repositories that a monitor reads. */
    List<Long> sourceRepositoryIds(long monitorId);

    /**
     * The mirrored repositories that lose a use when the monitor goes: the ones with its provider-stable id, also under
     * a name that a rename left.
     */
    List<Long> removalRepositoryIds(long monitorId);
}
