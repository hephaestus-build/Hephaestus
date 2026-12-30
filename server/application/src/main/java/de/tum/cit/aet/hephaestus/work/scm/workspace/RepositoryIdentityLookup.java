package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
import java.util.Optional;

/** Reads a repository's provider-reported identity without creating or changing its mirror. */
public interface RepositoryIdentityLookup {
    IntegrationKind kind();

    /** External lookup; callers must recheck the connection before a subsequent local write. */
    Optional<RepositoryIdentity> resolve(long workspaceId, ConnectionFencingToken grant, String fullPath);
}
