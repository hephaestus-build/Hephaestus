package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * What Workspaces reads about the source connection of a workspace: the GitHub or GitLab connection that its
 * repositories come from. Connections implements it. It returns projections and never a credential.
 */
public interface WorkspaceSourceConnection {
    /**
     * The kind of the workspace's active source connection.
     *
     * @throws IllegalStateException when the workspace has more than one active source connection
     */
    Optional<IntegrationKind> activeKind(long workspaceId);

    /**
     * {@link #activeKind} of each of these workspaces, by workspace ID. A workspace without one is absent.
     *
     * @throws IllegalStateException when one of them has more than one active source connection
     */
    Map<Long, IntegrationKind> activeKinds(Collection<Long> workspaceIds);

    /** Whether a provider refused the credential of an active GitHub or GitLab connection of the workspace. */
    boolean credentialRefused(long workspaceId);

    /** The installation of the workspace's active GitHub App connection. */
    Optional<Long> appInstallationId(long workspaceId);

    /** The provider instance that the active source connection reads from. */
    Optional<SourceInstance> activeInstance(long workspaceId);

    /** The identity provider of {@link #activeInstance}, once anything from that instance was recorded. */
    Optional<Long> activeIdentityProviderId(long workspaceId);

    /**
     * Whether a source connection of the workspace syncs now, or syncs once its setup ends: a pending or
     * active GitHub or GitLab connection.
     */
    boolean syncsMembers(long workspaceId);

    /** When the active source connection was made. The connection keeps this time when it reconnects. */
    Optional<Instant> activeCreatedAt(long workspaceId);

    /** Whether the active source connection holds the token that its sync reads with. */
    SyncCredential syncCredential(long workspaceId);

    /** @param serverUrl the instance's base URL, the public host when the connection names none */
    record SourceInstance(IntegrationKind kind, String serverUrl) {}

    sealed interface SyncCredential {
        /** No active source connection, or one that needs no stored token, such as a GitHub App. */
        record NotNeeded() implements SyncCredential {}

        record Present() implements SyncCredential {}

        /** A personal access token connection that stores no usable token. */
        record Missing(IntegrationKind kind) implements SyncCredential {}

        record Unreadable(long connectionId, IntegrationKind kind) implements SyncCredential {}
    }
}
