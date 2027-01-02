package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

import java.util.Set;

public interface LinkHosts {
    /**
     * The hosts that a link in a message may lead to: the instance's own host and those of the workspace's active
     * connections. It reads the connections each time, so ask once for each message.
     */
    Set<String> of(long workspaceId);
}
