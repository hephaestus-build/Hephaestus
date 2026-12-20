package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

public interface WorkspacePurgeAdmission {
    /**
     * Call after the workspace purge guards pass, during erasure replay with writers stopped, or when a person's
     * erasure ends their personal space after it suspended the space.
     */
    void admitWorkspacePurge(long workspaceId);
}
