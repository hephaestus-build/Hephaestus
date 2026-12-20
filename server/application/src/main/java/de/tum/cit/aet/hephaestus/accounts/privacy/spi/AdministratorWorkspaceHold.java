package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * Holds the workspaces of the administrator who authorized an erasure, before a step locks the administrator's account
 * row. A workspace purge holds the workspace row first and, at its end, deletes the memberships, which updates the
 * account row of each member. So the step and the purge meet at the workspace row, where neither holds a row that the
 * other needs.
 */
public interface AdministratorWorkspaceHold {
    /**
     * Share-locks, in id order and until the caller's transaction ends, every team workspace that has a membership row
     * of the account. An ended membership counts too: the purge deletes it as well. A membership that commits after
     * this read is not held. A purge of its workspace can then still end the step in a deadlock, and a later pass
     * repeats the step.
     */
    void holdWorkspacesOf(long administratorAccountId);
}
