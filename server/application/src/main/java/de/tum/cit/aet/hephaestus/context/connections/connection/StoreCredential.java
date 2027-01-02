package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The one place that stores the credential of a connection, so each way to get a new one has the same effects. */
@Component
@RequiredArgsConstructor
public class StoreCredential {
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final ConnectionChangeLogWriter history;
    private final CredentialBundleConverter converter;
    private final CredentialReader credentials;
    private final ApplicationEventPublisher events;

    /**
     * Stores {@code credential} in the transaction that decided about it. The history names who replaced a credential
     * that an active connection used. The first credential of a connection is part of its connect, which has its own
     * entry. The event names the problem that kept the syncs of an active connection from the provider, if the new
     * credential ends one.
     *
     * @param credential null if the provider gives this connection none, as for an installation of the GitHub App
     * @throws TokenInUseException if Hephaestus renews this token and another active connection holds it
     * @throws org.springframework.dao.OptimisticLockingFailureException if the connection changed after it was read
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Connection store(Connection connection, @Nullable CredentialBundle credential, Cause cause) {
        boolean active = connection.getState() == ConnectionState.ACTIVE;
        boolean replaces = active && connection.hasCredentials();
        ConnectionProblem problem = connection.problem();
        ConnectionProblemType ended = problem != null && problem.type().stopsSync() ? problem.type() : null;
        requireOneHolder(connection, credential);
        connection.setCredentials(credential, converter);
        connection.setConfig(connection.getConfig().withNewToken());
        try {
            // The flush compares the version, so a stale row ends here and not after its history and its event.
            Connection stored = connections.saveAndFlush(connection);
            if (credential == null) {
                // A new grant of the same installation ends no problem, so a problem that stops the sync goes on.
                if (active && ended == null) events.publishEvent(stored.accessRestored(false, null));
                return stored;
            }
            if (replaces) {
                history.record(stored, ConnectionState.ACTIVE, ConnectionState.ACTIVE, cause);
            }
            events.publishEvent(new ConnectionCredentialsReplacedEvent(
                    stored.getId(),
                    stored.getWorkspaceId(),
                    stored.getKind(),
                    ended,
                    ended == null ? null : stored.getUpdatedAt()));
            if (replaces) events.publishEvent(stored.accessRestored(false, null));
            // The event ends a report of a shared token, and only then does the index see this row.
            connections.flush();
            return stored;
        } catch (DataIntegrityViolationException violation) {
            if (TokenInUseException.caused(violation)) throw new TokenInUseException(violation);
            throw violation;
        }
    }

    /**
     * The index decides between two at once. It cannot see a token that nothing named yet, or one that its holders
     * already shared.
     */
    private void requireOneHolder(Connection connection, @Nullable CredentialBundle credential) {
        String digest = connection.digestOf(credential);
        if (digest == null) return;
        var kind = connection.getKind();
        boolean used = organization.any(
                kind,
                workspace -> connections.findStoredTokens(workspace, kind.name()).stream()
                        .anyMatch(other -> !Objects.equals(other.getId(), connection.getId())
                                && other.getOrigin().equals(connection.getOrigin())
                                && digest.equals(credentials.tokenDigest(kind, other))));
        if (used) throw new TokenInUseException(null);
    }
}
