package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;

/** Whether a workspace's monitor of a repository confirmed it public recently ({@link PublicRepositoryVisibility}). */
public interface RepositoryVisibilityConfirmations {
    boolean confirmedPublic(long workspaceId, long nativeId);

    /** The monitors that can reach their repository on the provider. */
    List<AvailableMonitor> availableMonitors(long workspaceId);

    /**
     * @param nativeId the provider's id of the repository
     * @param confirmedPublic whether the monitor confirmed the repository public recently
     */
    record AvailableMonitor(long nativeId, boolean confirmedPublic) {}
}
