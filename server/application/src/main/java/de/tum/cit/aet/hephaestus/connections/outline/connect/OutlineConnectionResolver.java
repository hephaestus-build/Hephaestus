package de.tum.cit.aet.hephaestus.connections.outline.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineConnectionResolver implements OutlineAccess {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final WorkspaceLocks workspaces;
    private final IntegrationAttention attention;

    @Override
    public Optional<Install> find(IntegrationRef ref) {
        if (ref.kind() != IntegrationKind.OUTLINE) return Optional.empty();
        return active(ref.workspaceId())
                .filter(row -> ref.connectionId() == null || ref.connectionId().equals(row.getId()))
                .filter(row -> ref.instanceKey() == null || ref.instanceKey().equals(row.getInstanceKey()))
                .map(row -> {
                    var config = (ConnectionConfig.OutlineConfig) row.getConfig();
                    return new Install(
                            new Grant(
                                    new IntegrationRef(
                                            ref.kind(), ref.workspaceId(), row.getInstanceKey(), row.getId()),
                                    Objects.requireNonNull(config.serverUrl()),
                                    row.getLifecycleGeneration(),
                                    row.getCredentialsGeneration()),
                            () -> credentials
                                    .credentialsOf(row)
                                    .filter(BearerToken.class::isInstance)
                                    .map(BearerToken.class::cast));
                });
    }

    @Override
    public Optional<Install> current(Grant grant) {
        return find(grant.ref()).filter(install -> grant.equals(install.grant()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Grant grant) {
        // The workspace before the connection, as a purge locks them. The mirror starts a fresh transaction for each
        // attempt. Lock before the first binding read.
        return workspaces.holdActive(grant.workspaceId())
                && connections
                        .findAndLockLifecycleConnection(grant.connectionId(), grant.workspaceId())
                        .isPresent()
                && current(grant).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHold(Grant grant) {
        // The lock compares the stored generations, and this transaction may hold an older copy of the row. The read
        // that follows still asks the database for the workspace and for another connection.
        return connections
                        .tryHoldGrant(
                                grant.workspaceId(),
                                grant.connectionId(),
                                grant.lifecycleGeneration(),
                                grant.credentialsGeneration())
                        .isPresent()
                && current(grant).isPresent();
    }

    @Override
    public void observeKey(Grant grant, String key, boolean refused) {
        try {
            attention.observeCredential(IntegrationKind.OUTLINE, grant.workspaceId(), key, refused);
        } catch (RuntimeException e) {
            // The next answer about this key brings the record again. It must not replace the answer of Outline.
            log.warn(
                    "Could not record whether Outline accepts a key: workspaceId={}, error={}",
                    grant.workspaceId(),
                    e.getClass().getSimpleName());
        }
    }

    public Connection requireActiveConnection(long workspaceId) {
        return active(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    private Optional<Connection> active(long workspaceId) {
        var rows = connections.findConnected(workspaceId, IntegrationKind.OUTLINE);
        if (rows.size() != 1) return Optional.empty();
        var row = rows.getFirst();
        if (row.getState() != IntegrationState.ACTIVE
                || row.getInstanceKey() == null
                || row.getInstanceKey().isBlank()
                || !(row.getConfig() instanceof ConnectionConfig.OutlineConfig config)
                || config.serverUrl() == null
                || config.serverUrl().isBlank()) return Optional.empty();
        return Optional.of(row);
    }
}
