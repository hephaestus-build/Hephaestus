package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** The GitLab groups that a workspace is or was connected to. */
@NamedInterface(name = "api", propagate = false)
public interface GitLabGroups {
    /** The group of the disconnected connection to {@code serverUrl}, which a reconnect must keep. */
    Optional<Long> findDisconnected(long workspaceId, String serverUrl);

    /** Whether the workspace has, or had, a connection to a group: its namespace is a group's, not a person's. */
    boolean belongsToGroup(long workspaceId);
}
