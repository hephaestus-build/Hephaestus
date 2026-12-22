package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

/** The GitLab groups that a workspace is or was connected to. */
public interface GitLabGroups {
    /** Whether the workspace has, or had, a connection to a group: its namespace is a group's, not a person's. */
    boolean belongsToGroup(long workspaceId);
}
