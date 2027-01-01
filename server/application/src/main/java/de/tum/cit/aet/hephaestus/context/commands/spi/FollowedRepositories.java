package de.tum.cit.aet.hephaestus.context.commands.spi;

import java.util.Optional;

/** Which repositories a workspace follows. The token of a connection can reach more. */
public interface FollowedRepositories {
    /** The present path of a repository that the workspace follows through this connection, by the provider's own ID. */
    Optional<String> path(long workspaceId, long connectionId, long nativeId);
}
