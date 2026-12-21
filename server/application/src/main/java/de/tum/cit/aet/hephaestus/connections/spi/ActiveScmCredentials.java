package de.tum.cit.aet.hephaestus.connections.spi;

import java.util.Optional;

/** Credentials for provider requests from an active workspace with one active SCM connection. */
@SourceControlContract
public interface ActiveScmCredentials {
    /** Whether the workspace still uses this connection and credential generation. */
    boolean isCurrent(long workspaceId, ActiveScm credential);

    /**
     * Reads the personal access token for GitHub PAT and GitLab connections. A GitHub App uses its installation
     * identity instead. An unreadable credential leaves the caller's transaction usable.
     */
    Optional<ActiveScm> withToken(long workspaceId);

    /** Reads the same credential for restore without recording a change in credential health. */
    Optional<ActiveScm> withReadOnlyToken(long workspaceId);
}
