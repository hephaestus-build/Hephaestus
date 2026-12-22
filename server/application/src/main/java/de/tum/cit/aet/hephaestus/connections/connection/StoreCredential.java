package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The one place that stores the credential of a connection, so each way to get a new one has the same effects. */
@Component
@RequiredArgsConstructor
public class StoreCredential {
    private final ConnectionRepository connections;
    private final ConnectionAuditRepository history;
    private final CredentialBundleConverter converter;
    private final ApplicationEventPublisher events;

    /**
     * Stores {@code credential} in the transaction that decided about it. The history names who replaced a credential
     * that an active connection used. The first credential of a connection is part of its connect, which has its own
     * entry.
     *
     * @param credential null if the provider gives this connection none, as for an installation of the GitHub App
     * @throws org.springframework.dao.OptimisticLockingFailureException if the connection changed after it was read
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Connection store(Connection connection, @Nullable CredentialBundle credential, Cause cause) {
        boolean replaces = connection.getState() == IntegrationState.ACTIVE && connection.hasCredentials();
        connection.setCredentials(credential, converter);
        if (connection.getConfig() instanceof ConnectionConfig.GitLabConfig gitLab) {
            connection.setConfig(gitLab.withTokenMetadata(null));
        }
        // The flush compares the version, so a stale row ends here and not after its history and its event.
        Connection stored = connections.saveAndFlush(connection);
        if (credential == null) return stored;
        if (replaces) {
            history.save(ConnectionAudit.of(stored, IntegrationState.ACTIVE, IntegrationState.ACTIVE, cause));
        }
        events.publishEvent(
                new ConnectionCredentialsReplacedEvent(stored.getId(), stored.getWorkspaceId(), stored.getKind()));
        return stored;
    }
}
