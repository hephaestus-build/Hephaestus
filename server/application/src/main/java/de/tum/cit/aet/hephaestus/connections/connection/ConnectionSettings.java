package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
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
    private final ProviderResourceRepairs resourceRepairs;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Mutates the active connection's config. The mutator must be pure: it runs again after the lifecycle lock
     * refreshes the current config, so a concurrent project stop or other setting is retained.
     */
    @Transactional
    public Optional<Connection> update(
            long workspaceId, IntegrationKind kind, UnaryOperator<ConnectionConfig> mutator) {
        return connectionRepository.findActive(workspaceId, kind).flatMap(connection -> {
            ConnectionConfig planned = connection.getConfig().updatedBy(mutator);
            // The copy fence comes before the identity coordination and the connection row (ProviderSyncLocks).
            boolean plannedMove = movesNamespace(connection.getConfig(), planned);
            if (plannedMove) sourceNamespaces.holdBeforeConnection();
            Class<?> mode = connection.getConfig().getClass();
            var credential = resourceRepairs.retainedCredential(connection);
            var identities = new ArrayList<>(resourceRepairs.resources(
                    ProviderResourceRepairs.ref(connection), connection.getConfig(), credential));
            identities.addAll(resourceRepairs.resources(ProviderResourceRepairs.ref(connection), planned, credential));
            resourceRepairs.requireAdoptableChange(connection, planned, credential);
            connectionRepository.acquireLifecycleLock(connection.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(connection);
            if (connection.getState() != IntegrationState.ACTIVE) return Optional.empty();
            if (!mode.equals(connection.getConfig().getClass()))
                throw new TransientDataAccessResourceException("The connection mode changed during its config update");
            ConnectionConfig next = connection.getConfig().updatedBy(mutator);
            var currentCredential = resourceRepairs.retainedCredential(connection);
            var current = new ArrayList<>(resourceRepairs.resources(
                    ProviderResourceRepairs.ref(connection), connection.getConfig(), currentCredential));
            current.addAll(resourceRepairs.resources(ProviderResourceRepairs.ref(connection), next, currentCredential));
            resourceRepairs.requireCoordinated(identities, current);
            resourceRepairs.requireAdoptable(ProviderResourceRepairs.ref(connection), next, currentCredential);
            boolean namespaceChanged = movesNamespace(connection.getConfig(), next);
            // The copy fence was not taken before the lock, and it cannot be taken after it.
            if (namespaceChanged && !plannedMove)
                throw new TransientDataAccessResourceException(
                        "The connection server changed during its config update");
            connection.setConfig(next);
            if (namespaceChanged) sourceNamespaces.ensure(kind, next);
            return Optional.of(connectionRepository.save(connection));
        });
    }

    private static boolean movesNamespace(ConnectionConfig current, ConnectionConfig next) {
        return !Objects.equals(current.configuredUrl(), next.configuredUrl());
    }
}
