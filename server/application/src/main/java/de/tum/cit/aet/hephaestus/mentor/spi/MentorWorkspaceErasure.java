package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Erases every account's mentor rows that came through Slack in one workspace, in the caller's transaction: on a Slack
 * disconnect or restore. A team's app questions stay; a workspace purge erases them. A person's app questions stay with
 * both.
 */
public interface MentorWorkspaceErasure {
    /** Locks all of the workspace's mentor sources in id order across the Slack and workspace phases of a purge. */
    void lockWorkspaceSources(long workspaceId);

    void eraseSlackRows(long workspaceId);
}
