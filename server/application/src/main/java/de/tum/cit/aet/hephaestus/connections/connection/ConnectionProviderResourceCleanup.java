package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.SweepRowFailures;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Credentials expire independently of durable provider-resource-cleanup fences (ADR 0101). */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Credential expiry names each connection and workspace; unresolved provider identity remains global")
public class ConnectionProviderResourceCleanup {
    private static final Logger log = LoggerFactory.getLogger(ConnectionProviderResourceCleanup.class);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    static final Duration WINDOW = Duration.ofHours(24);
    private final ConnectionRepository connections;
    private final CredentialBundleConverter converter;
    private final ProviderResourceAdoption adoption;
    private final ProviderResourceOperations operations;
    private final ProviderResourceRegistrations registrations;
    private final ProviderResourceCleanupDispatcher dispatcher;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public ConnectionProviderResourceCleanup(
            ConnectionRepository connections,
            CredentialBundleConverter converter,
            ProviderResourceAdoption adoption,
            ProviderResourceOperations operations,
            ProviderResourceRegistrations registrations,
            ProviderResourceCleanupDispatcher dispatcher,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.connections = connections;
        this.converter = converter;
        this.adoption = adoption;
        this.operations = operations;
        this.registrations = registrations;
        this.dispatcher = dispatcher;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionProviderResourceCleanupRequested requested) {
        transactions.executeWithoutResult(status -> {
            connections
                    .findByIdAndWorkspaceId(requested.connectionId(), requested.workspaceId())
                    .filter(connection -> connection.getState() == ConnectionState.DISCONNECTED
                            && connection.getProviderResourceCleanupRequestedAt() != null)
                    .ifPresent(connection -> {
                        adoption.coordinate(connection);
                        if (connections
                                .findAndLockLifecycleConnection(connection.getId(), requested.workspaceId())
                                .isEmpty()) return;
                        Objects.requireNonNull(entityManager).refresh(connection);
                        if (connection.getState() == ConnectionState.DISCONNECTED
                                && connection.getProviderResourceCleanupRequestedAt() != null)
                            captureIfNeeded(connection);
                    });
        });
        for (var operation : operations.forConnection(requested.workspaceId(), requested.connectionId())) {
            dispatcher.dispatch(operation.getId());
        }
    }

    @ApplicationModuleListener
    public void on(ConnectionCredentialsReplacedEvent replaced) {
        operations.retryWithRestoredAuthorization(replaced.workspaceId(), replaced.connectionId());
    }

    /**
     * Sends a disconnected connection's removals at a provider now, one after another, until {@code deadline}. A removal
     * that the deadline or the provider stops stays recorded with its outcome, as after any disconnect.
     */
    public void removeNow(long workspaceId, long connectionId, Instant deadline) {
        for (var operation : operations.forConnection(workspaceId, connectionId)) {
            if (!clock.instant().isBefore(deadline)) return;
            dispatcher.dispatch(operation.getId());
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void removeForErasure(Connection pending) {
        adoption.coordinate(pending);
        connections.acquireLifecycleLock(pending.getId(), pending.getWorkspaceId());
        Objects.requireNonNull(entityManager).refresh(pending);
        if (pending.getState() != ConnectionState.DISCONNECTED) return;
        captureIfNeeded(pending);
        // Erasure never waits for provider proof or retains a credential beyond its existing deadline.
        releaseFootprint(pending);
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT10M")
    @SchedulerLock(name = "provider-resource-cleanup-expiry", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void expire() {
        Instant cutoff = clock.instant().minus(WINDOW);
        for (Connection expired :
                connections
                        .findByStateAndProviderResourceCleanupRequestedAtBeforeOrderByProviderResourceCleanupRequestedAtAsc(
                                ConnectionState.DISCONNECTED, cutoff)) {
            long workspaceId = expired.getWorkspaceId();
            try {
                transactions.executeWithoutResult(status -> {
                    adoption.coordinate(expired);
                    connections.acquireLifecycleLock(expired.getId(), workspaceId);
                    connections
                            .findByIdAndWorkspaceId(expired.getId(), workspaceId)
                            .filter(connection -> connection.getState() == ConnectionState.DISCONNECTED)
                            .filter(connection -> connection.getProviderResourceCleanupRequestedAt() != null
                                    && connection
                                            .getProviderResourceCleanupRequestedAt()
                                            .isBefore(cutoff))
                            .ifPresent(connection -> {
                                captureIfNeeded(connection);
                                releaseFootprint(connection);
                            });
                });
            } catch (RuntimeException failure) {
                SweepRowFailures.skipUnlessTransient(
                        log, "provider-resource-cleanup-expiry", workspaceId, expired.getId(), failure);
            }
        }
    }

    private void releaseFootprint(Connection connection) {
        registrations.forgetHooks(connection);
        connection.releaseProviderFootprint(converter);
    }

    private void captureIfNeeded(Connection connection) {
        if (!connection.providerOperationWasCaptured()) {
            registrations.requestRemoval(connection);
            connection.markProviderOperationCaptured();
        }
    }
}
