package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** The syncs while a migration runs, and while a migration of the job table holds its lock. */
@Isolated("its locks on the job table and its migration stop the syncs of every workspace")
class SyncsDuringMigrationIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private SyncJobService syncJobService;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private SyncConnections syncConnections;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceSummaryQuery workspaceQueries;

    @Autowired
    private ApplicationEventPublisher events;

    /** The clock of {@link #impatientService}, which writes the progress of a sync at most once per interval. */
    private final MutableClock clock = MutableClock.atFixedInstant();

    private Workspace workspace;
    private Connection connection;

    @BeforeEach
    void setUp() {
        User owner = persistUser("sync-migration-owner");
        workspace = createWorkspace(
                "sync-migration", "Sync During Migration Test", "sync-migration-org", AccountType.ORG, owner);
        connection = connectionRepository.save(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(Unique.id(), null)));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connectionRepository.save(connection);
    }

    private SyncJobRequest reconciliation() {
        return new SyncJobRequest(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
    }

    /**
     * The service with transactions that wait 200 ms for a lock. The test holds the table lock until each of them gave
     * up, so the length of the wait decides nothing.
     */
    private SyncJobService impatientService() {
        var impatient = new TransactionTemplate(transactionManager) {
            @Override
            public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
                return super.execute(status -> {
                    jdbcTemplate.execute("SET LOCAL lock_timeout = '200ms'");
                    return action.doInTransaction(status);
                });
            }
        };
        return new SyncJobService(syncJobRepository, syncConnections, workspaceQueries, events, impatient, clock);
    }

    private SyncJobStatus status(SyncJobService.Started started) {
        return syncJobRepository.findById(started.job().getId()).orElseThrow().getStatus();
    }

    @Test
    void shouldReserveNoSyncSlotWhileAMigrationRunsAndCancelOneReservedBeforeIt() throws Exception {
        var reserved = syncJobService.beginJob(reconciliation());
        var ran = new AtomicBoolean();

        try (var _ = RunningMigration.start(dataSource)) {
            syncJobService.executeBody(reserved, handle -> ran.set(true));
            SyncJob job = syncJobRepository.findById(reserved.job().getId()).orElseThrow();
            assertThat(job.getStatus())
                    .as("a sync reserved before the migration is not left PENDING")
                    .isEqualTo(SyncJobStatus.CANCELLED);
            assertThat(job.getErrorSummary()).isEqualTo(SyncJobService.MIGRATION_RAN);

            assertThatThrownBy(() -> syncJobService.beginJob(reconciliation()))
                    .isInstanceOf(MaintenanceInProgressException.class);
            assertThat(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                            workspace.getId(), connection.getId(), SyncJobStatus.ACTIVE))
                    .as("no slot is reserved during the migration")
                    .isEmpty();
        }
        assertThat(ran).isFalse();

        syncJobService.run(reconciliation(), handle -> ran.set(true));
        assertThat(ran).isTrue();
    }

    @Test
    void shouldRefuseToStartASyncInAnyStatementShapeWhileAMigrationRuns() throws Exception {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.INITIAL,
                SyncJobTrigger.MANUAL,
                null));

        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> jdbcTemplate.update(
                            "UPDATE sync_job SET status = 'RUNNING', heartbeat_at = now() WHERE id = ?", job.getId()))
                    .hasMessageContaining("takes no new lease");
            jdbcTemplate.update("UPDATE sync_job SET status = 'FAILED', finished_at = now() WHERE id = ?", job.getId());
            assertThatThrownBy(() -> jdbcTemplate.update(
                            "UPDATE sync_job SET status = 'RUNNING', finished_at = NULL, heartbeat_at = now() WHERE id = ?",
                            job.getId()))
                    .as("a sync that ended takes no new lease either")
                    .hasMessageContaining("takes no new lease");
            assertThatThrownBy(() -> jdbcTemplate.update(
                            "UPDATE sync_job SET status = 'PENDING', finished_at = NULL WHERE id = ?", job.getId()))
                    .as("nor does it reserve the slot again")
                    .hasMessageContaining("takes no new lease");
            assertThatThrownBy(() -> syncJobRepository.saveAndFlush(new SyncJob(
                            workspace.getId(),
                            connection.getId(),
                            IntegrationKind.GITHUB,
                            SyncJobType.RECONCILIATION,
                            SyncJobTrigger.MANUAL,
                            null)))
                    .as("a new PENDING row reserves no slot")
                    .hasMessageContaining("takes no new lease");
        }
    }

    @Test
    void shouldCancelASyncWhoseClaimATableLockRefusedAndRecordItAtTheNextHeartbeat() throws Exception {
        var impatient = impatientService();
        var started = impatient.beginJob(reconciliation());
        var ran = new AtomicBoolean();

        try (java.sql.Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE sync_job IN ACCESS EXCLUSIVE MODE");
            try {
                impatient.executeBody(started, handle -> ran.set(true));
            } finally {
                ddl.rollback();
            }
        }
        assertThat(ran).isFalse();
        assertThat(status(started)).isEqualTo(SyncJobStatus.PENDING);

        impatient.refreshLeases();

        SyncJob job = syncJobRepository.findById(started.job().getId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(job.getErrorSummary()).isEqualTo(SyncJobService.DATABASE_BUSY);
    }

    /** A sync that ran keeps its success when its progress and its outcome had to wait for a table lock. */
    @Test
    void shouldRecordASuccessThatATableLockKeptFromBeingWrittenAsASuccess() throws Exception {
        var impatient = impatientService();
        var started = impatient.beginJob(reconciliation());

        try (java.sql.Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            ddl.setAutoCommit(false);
            try {
                impatient.executeBody(started, handle -> {
                    try {
                        statement.execute("LOCK TABLE sync_job IN ACCESS EXCLUSIVE MODE");
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                    // A progress report that the table lock refuses must not stop the sync, and it stays pending.
                    handle.progress(1, 2, SyncProgress.of(SyncPhase.ISSUES, "Issues"));
                    try {
                        ddl.rollback();
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                    clock.advance(Duration.ofSeconds(SyncJobHandle.MIN_WRITE_INTERVAL_SECONDS));
                    impatient.flushBufferedProgress();
                    assertThat(jdbcTemplate.queryForObject(
                                    "SELECT items_processed FROM sync_job WHERE id = ?",
                                    Integer.class,
                                    started.job().getId()))
                            .as("the flush writes the progress that the lock refused")
                            .isEqualTo(1);
                    try {
                        statement.execute("LOCK TABLE sync_job IN ACCESS EXCLUSIVE MODE");
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
            } finally {
                ddl.rollback();
            }
        }
        assertThat(status(started)).isEqualTo(SyncJobStatus.RUNNING);

        impatient.refreshLeases();

        assertThat(status(started)).isEqualTo(SyncJobStatus.SUCCEEDED);
    }
}
