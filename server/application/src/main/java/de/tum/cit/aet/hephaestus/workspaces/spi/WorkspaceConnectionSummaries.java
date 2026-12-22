package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the workspace pages and lists show about the connections of a workspace. Connections implements it. It returns
 * display data, and never reads a credential.
 */
public interface WorkspaceConnectionSummaries {
    /** The display data of one workspace's source connection. */
    Summary of(long workspaceId);

    /** The source kind and the active provider hosts of each listed workspace, from one read of the connections. */
    Map<Long, Listing> listings(Collection<Long> workspaceIds);

    /**
     * @param kind the kind of the workspace's active GitHub or GitLab connection, or null without one
     * @param serverUrl the server of that connection, or null without one
     */
    record Summary(@Nullable IntegrationKind kind, @Nullable String serverUrl) {}

    /**
     * @param sourceKind the kind of the workspace's active GitHub or GitLab connection, or null without one
     * @param providerHosts hosts of active connections only. Workspaces adds its own addresses.
     */
    record Listing(@Nullable IntegrationKind sourceKind, Set<String> providerHosts) {}
}
