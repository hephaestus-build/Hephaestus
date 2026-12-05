package de.tum.cit.aet.hephaestus.workspace.spi;

/** Whether a workspace's monitor of a repository confirmed it public recently ({@link PublicRepositoryVisibility}). */
public interface RepositoryVisibilityConfirmations {
    boolean confirmedPublic(long workspaceId, String nameWithOwner, long nativeId);
}
