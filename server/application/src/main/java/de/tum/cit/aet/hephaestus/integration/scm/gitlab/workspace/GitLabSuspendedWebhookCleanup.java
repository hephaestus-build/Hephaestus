package de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionMaintenanceQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Captures suspended connections' immutable hook targets, including work whose event was lost. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabSuspendedWebhookCleanup {

    static final String LOCK_NAME = "gitlab-suspended-webhook-cleanup";

    private static final Logger log = LoggerFactory.getLogger(GitLabSuspendedWebhookCleanup.class);

    private final ConnectionCommands connections;
    private final ConnectionMaintenanceQueries maintenanceQueries;
    private final ProviderResourceRepairs repairs;
    private final ProviderResourceRegistrations registrations;
    private final TransactionTemplate transactions;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public GitLabSuspendedWebhookCleanup(
            ConnectionCommands connections,
            ConnectionMaintenanceQueries maintenanceQueries,
            ProviderResourceRepairs repairs,
            ProviderResourceRegistrations registrations,
            PlatformTransactionManager transactionManager) {
        this.connections = connections;
        this.maintenanceQueries = maintenanceQueries;
        this.repairs = repairs;
        this.registrations = registrations;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Capture commits under the lifecycle lock; the ADR 0101 dispatcher calls the provider afterwards. */
    @SuppressWarnings("PMD.PreserveStackTrace") // Provider exceptions can contain secrets; only their class may escape.
    public void remove(long workspaceId, long connectionId) {
        try {
            transactions.executeWithoutResult(status -> {
                var candidate = connections
                        .findHeldConnection(workspaceId, connectionId)
                        .orElse(null);
                if (candidate == null) return;
                repairs.coordinate(candidate);
                connections.holdLifecycleLock(workspaceId, connectionId);
                var connection = connections
                        .findHeldConnection(workspaceId, connectionId)
                        .orElse(null);
                if (connection == null) return;
                Objects.requireNonNull(entityManager).refresh(connection);
                if (connection.getKind() != IntegrationKind.GITLAB
                        || connection.getState() != IntegrationState.SUSPENDED
                        || !(connection.getConfig() instanceof GitLabConfig)) return;
                registrations.requestRemoval(connection, true);
            });
        } catch (RuntimeException failure) {
            log.warn(
                    "GitLab suspended webhook cleanup failed: workspaceId={}, connectionId={}, failure={}",
                    workspaceId,
                    connectionId,
                    failure.getClass().getSimpleName());
            throw new IllegalStateException("GitLab webhook cleanup failed for connection " + connectionId);
        }
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT30M", lockAtLeastFor = "PT30S")
    @WorkspaceAgnostic("Finds suspended GitLab hooks across workspaces; each removal takes its scoped lifecycle lock")
    public void reconcile() {
        for (var candidate : maintenanceQueries.findSuspendedGitLabWebhookCandidates()) {
            try {
                remove(candidate.workspaceId(), candidate.connectionId());
            } catch (RuntimeException ignored) {
                // remove records the failure; this hook stays stored for the next sweep while other workspaces proceed.
            }
        }
    }
}
