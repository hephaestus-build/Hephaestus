package de.tum.cit.aet.hephaestus.workspaces.spi;

public interface WorkspaceProvisioning {
    void bootstrapDefaultPatWorkspace();

    void bootstrapDefaultGitLabPatWorkspace();
}
