package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Repository sync writes under the connection that supplied the data. The caller must hold a transaction. */
@NamedInterface(name = "connection", propagate = false)
public interface RepositorySourceLocks {
    /** Locks the active source while its monitor records the provider that issued the native ID. */
    Optional<Long> lockProviderId(long workspaceId, long connectionId);

    /** Waits for the connection and checks the credential and its generation on the locked row. */
    Optional<RepositorySources.Answer> lockRepositoryAnswer(
            long workspaceId, long providerId, long connectionId, long credentialGeneration, long lifecycleGeneration);

    /** Stores the path reported for the group of the held grant. Returns its immutable provider ID. */
    Optional<Long> recordGroupPath(long workspaceId, ConnectionFencingToken grant, String path);

    /** Applies a roster under the exact grant that read it. The caller already holds the workspace and accounts. */
    int applyRoster(ProviderSync sync, ConnectionFencingToken grant, ProviderMembers.Update update);
}
