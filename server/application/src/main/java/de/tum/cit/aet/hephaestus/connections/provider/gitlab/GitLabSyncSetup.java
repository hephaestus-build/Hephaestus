package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

/** Connection work before project discovery. */
public interface GitLabSyncSetup {
    void rotateTokenIfNeeded(long workspaceId);
}
