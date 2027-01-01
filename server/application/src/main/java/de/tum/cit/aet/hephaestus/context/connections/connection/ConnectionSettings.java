package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Changes the stored settings of an active connection. */
@Component
@RequiredArgsConstructor
public class ConnectionSettings {
    private final ConnectionRepository connectionRepository;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ConnectionResources resources;
    private final ProviderResourceAdoption adoption;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Mutates the active connection's config. The mutator must be pure: it runs again after the lifecycle lock
     * refreshes the current config, so a concurrent change of another setting is retained.
     */
    @Transactional
    public Optional<Connection> update(
            long workspaceId, IntegrationKind kind, UnaryOperator<ConnectionConfig> mutator) {
        return updateLocked(connectionRepository.findActive(workspaceId, kind), mutator);
    }

    @Transactional
    public Optional<Connection> update(WorkspaceConnectionRef ref, UnaryOperator<ConnectionConfig> mutator) {
        return updateLocked(active(ref), mutator);
    }

    private Optional<Connection> active(WorkspaceConnectionRef ref) {
        return connectionRepository
                .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                .filter(row -> row.getKind().equals(ref.kind()) && row.getState() == ConnectionState.ACTIVE);
    }

    private Optional<Connection> updateLocked(Optional<Connection> selected, UnaryOperator<ConnectionConfig> mutator) {
        return selected.flatMap(connection -> {
            ConnectionConfig planned = connection.getConfig().updatedBy(mutator);
            // The copy fence comes before the identity coordination and the connection row (ProviderSyncLocks).
            boolean plannedMove = movesNamespace(connection.getConfig(), planned);
            if (plannedMove) sourceNamespaces.holdBeforeConnection();
            Class<?> mode = connection.getConfig().getClass();
            var credential = resources.retainedCredential(connection);
            var identities = new ArrayList<>(resources.namedBy(connection.toRef(), connection.getConfig(), credential));
            identities.addAll(resources.namedBy(connection.toRef(), planned, credential));
            adoption.requireAdoptableChange(connection, planned, credential);
            connectionRepository.acquireLifecycleLock(connection.getId(), connection.getWorkspaceId());
            Objects.requireNonNull(entityManager).refresh(connection);
            if (connection.getState() != ConnectionState.ACTIVE) return Optional.empty();
            if (!mode.equals(connection.getConfig().getClass()))
                throw new TransientDataAccessResourceException("The connection mode changed during its config update");
            ConnectionConfig next = connection.getConfig().updatedBy(mutator);
            var currentCredential = resources.retainedCredential(connection);
            var current =
                    new ArrayList<>(resources.namedBy(connection.toRef(), connection.getConfig(), currentCredential));
            current.addAll(resources.namedBy(connection.toRef(), next, currentCredential));
            adoption.requireCoordinated(identities, current);
            adoption.requireAdoptable(ConnectionTarget.of(connection.toRef()), next, currentCredential);
            boolean namespaceChanged = movesNamespace(connection.getConfig(), next);
            // The copy fence was not taken before the lock, and it cannot be taken after it.
            if (namespaceChanged && !plannedMove)
                throw new TransientDataAccessResourceException(
                        "The connection server changed during its config update");
            connection.setConfig(next);
            if (namespaceChanged) connection.bindServer(sourceNamespaces.ensure(connection.getKind(), next));
            return Optional.of(connectionRepository.save(connection));
        });
    }

    /** Records the root only if the held token connection accepted this account ID. */
    @Transactional
    public void recordTokenOrganization(
            WorkspaceConnectionRef ref, long nativeId, String path, UnaryOperator<ConnectionConfig> bind) {
        updateLocked(active(ref), bind)
                .filter(c -> Long.toString(nativeId).equals(c.getConfig().tokenAccountId()))
                .ifPresent(c -> c.confirmRoot(new Connection.Root(nativeId, AccountType.ORG, path, null)));
    }

    private static boolean movesNamespace(ConnectionConfig current, ConnectionConfig next) {
        return !Objects.equals(current.configuredUrl(), next.configuredUrl());
    }
}
