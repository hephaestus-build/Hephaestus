package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Collection;
import java.util.List;

/** Connection names and checks for erasure within the caller's workspace transaction. */
@SourceControlContract
public interface ConnectionLoginErasure {
    /** Whether every one of these ids is a GitHub or GitLab connection of the workspace. */
    boolean allScm(long workspaceId, Collection<Long> connectionIds);

    /** Whether the workspace has, or had, a GitLab group connection: its namespace is a group's, not a person's. */
    boolean belongsToGitLabGroup(long workspaceId);

    /** The display names of these connections of the workspace. */
    List<String> names(long workspaceId, Collection<Long> connectionIds);

    /**
     * Names these connections of the workspace {@code label} and removes the login from their settings, moving their
     * version. Returns how many changed; a connection already erased is not counted again.
     */
    int erase(long workspaceId, Collection<Long> connectionIds, String label);
}
