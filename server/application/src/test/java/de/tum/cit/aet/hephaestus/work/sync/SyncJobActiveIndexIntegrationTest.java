package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionBusyException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncJobDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class SyncJobActiveIndexIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private SyncJobService syncJobService;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private SyncConnections syncConnections;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SyncStatusService syncStatusService;

    private Workspace workspace;
    private Connection connection;

    @BeforeEach
    void setUp() {
        User owner = persistUser("sync-index-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "sync-index-ws-" + System.nanoTime(),
                "Sync Active Index Test",
                "sync-index-org",
                AccountType.ORG,
                owner);
        connection = connectionRepository.save(new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "200",
                new ConnectionConfig.GitHubAppConfig(200L, "sync-index-org", null, Set.of())));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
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

    private SyncJobStatus status(SyncJobService.Started started) {
        return syncJobRepository.findById(started.job().getId()).orElseThrow().getStatus();
    }

    @Test
    void shouldPageHistoryByJobIdWhenTwoJobsHaveTheSameCreationTime() {
        var first = syncJobService.beginJob(reconciliation());
        syncJobService.executeBody(first, handle -> {});
        var second = syncJobService.beginJob(reconciliation());
        jdbcTemplate.update(
                "UPDATE sync_job SET created_at = now() WHERE workspace_id = ? AND connection_id = ?",
                workspace.getId(),
                connection.getId());

        var page = PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        var latest = syncStatusService.getJobs(workspace.getId(), connection.getId(), page);
        assertThat(latest.getTotalElements()).isEqualTo(2);
        assertThat(latest.getContent())
                .extracting(SyncJobDTO::id)
                .containsExactly(second.job().getId());
        assertThat(syncStatusService
                        .getJobs(workspace.getId(), connection.getId(), page.next())
                        .getContent())
                .extracting(SyncJobDTO::id)
                .containsExactly(first.job().getId());

        transactions.executeWithoutResult(
                status -> assertThat(syncJobRepository.pruneOldJobs(workspace.getId(), connection.getId(), 1))
                        .isEqualTo(1));
        assertThat(syncJobRepository.findById(first.job().getId())).isEmpty();
        assertThat(status(second)).isEqualTo(SyncJobStatus.PENDING);
    }

    @Test
    void shouldRequireTheJobTransactionToHoldTheConnection() {
        assertThatThrownBy(() -> syncConnections.holdForSync(workspace.getId(), connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldRejectAnotherWorkspacesConnectionBeforeReapingItsJobAndAtTheForeignKey() {
        var other = createWorkspace(
                "other-sync-" + System.nanoTime(),
                "Other sync workspace",
                "other-sync-org",
                AccountType.ORG,
                persistUser("other-sync-owner-" + System.nanoTime()));
        var stranded = syncJobService.beginJob(reconciliation());
        jdbcTemplate.update(
                "UPDATE sync_job SET created_at = now() - interval '3 minutes' WHERE id = ?",
                stranded.job().getId());
        var request = new SyncJobRequest(
                other.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);

        assertThat(syncConnections.findForSync(other.getId(), connection.getId()))
                .isEmpty();
        assertThatThrownBy(() -> syncJobService.beginJob(request)).isInstanceOf(EntityNotFoundException.class);
        assertThat(status(stranded)).isEqualTo(SyncJobStatus.PENDING);

        // Updating the existing row avoids a second active job that could fail on the unique index instead.
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE sync_job SET workspace_id = ? WHERE id = ?",
                        other.getId(),
                        stranded.job().getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_sync_job_connection_workspace");
    }

    @Test
    @Transactional
    void shouldReadTheCurrentStateUnderLockEvenWhenTheActiveEntityIsAlreadyManaged() {
        connectionRepository.flush();
        var managed = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(managed.getState()).isEqualTo(IntegrationState.ACTIVE);
        jdbcTemplate.update(
                "UPDATE connection SET state = 'UNINSTALLED' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                connection.getId());

        assertThatThrownBy(() -> syncJobService.beginJob(reconciliation()))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessageContaining("UNINSTALLED");
    }

    @Test
    void shouldRefuseAdmissionWhenDisconnectCommitsWhileTheJobWaits() throws Exception {
        var disconnect = HeldTransaction.holdIn(
                transactions,
                jdbcTemplate,
                () -> jdbcTemplate.update(
                        "UPDATE connection SET state = 'UNINSTALLED' WHERE workspace_id = ? AND id = ?",
                        workspace.getId(),
                        connection.getId()));
        assertAdmissionWaitsAndFails(disconnect, "UNINSTALLED");
    }

    @Test
    void shouldRefuseAdmissionWhenTheWorkspaceIsSuspendedWhileTheJobWaits() throws Exception {
        var suspension = HeldTransaction.holdIn(
                transactions,
                jdbcTemplate,
                () -> jdbcTemplate.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId()));
        assertAdmissionWaitsAndFails(suspension, "SUSPENDED");
    }

    private void assertAdmissionWaitsAndFails(HeldTransaction change, String state) throws Exception {
        var admission = CompletableFuture.supplyAsync(() -> syncJobService.beginJob(reconciliation()));
        change.commitAfter(admission, () -> assertThat(admission).isNotDone());

        assertThatThrownBy(() -> admission.get(10, TimeUnit.SECONDS))
                .hasCauseInstanceOf(SyncStateConflictException.class)
                .cause()
                .hasMessageContaining(state);
        assertThat(syncJobRepository.findByConnectionIdAndWorkspaceId(
                        connection.getId(), workspace.getId(), Pageable.unpaged()))
                .isEmpty();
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
    void shouldCancelASyncWhoseClaimATableLockRefusedAndRecordItAtTheNextHeartbeat() throws Exception {
        var started = syncJobService.beginJob(reconciliation());
        var ran = new AtomicBoolean();

        try (java.sql.Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE sync_job IN ACCESS EXCLUSIVE MODE");
            try {
                syncJobService.executeBody(started, handle -> ran.set(true));
            } finally {
                ddl.rollback();
            }
        }
        assertThat(ran).isFalse();
        assertThat(status(started)).isEqualTo(SyncJobStatus.PENDING);

        syncJobService.refreshLeases();

        SyncJob job = syncJobRepository.findById(started.job().getId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(job.getErrorSummary()).isEqualTo(SyncJobService.DATABASE_BUSY);
    }

    /** A sync that ran keeps its success when its progress and its outcome had to wait for a table lock. */
    @Test
    void shouldRecordASuccessThatATableLockKeptFromBeingWrittenAsASuccess() throws Exception {
        var started = syncJobService.beginJob(reconciliation());

        try (java.sql.Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            ddl.setAutoCommit(false);
            try {
                syncJobService.executeBody(started, handle -> {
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
                    syncJobService.flushBufferedProgress();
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

        syncJobService.refreshLeases();

        assertThat(status(started)).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    /** A PENDING job that no runner claimed, such as on a replica that stopped, frees the slot after two minutes. */
    @Test
    void shouldLetTheNextSyncTakeTheSlotOfAnUnclaimedJobAfterTwoMinutes() {
        var stranded = syncJobService.beginJob(reconciliation());
        jdbcTemplate.update(
                "UPDATE sync_job SET created_at = now() - interval '3 minutes' WHERE id = ?",
                stranded.job().getId());
        var ran = new AtomicBoolean();

        syncJobService.run(reconciliation(), handle -> ran.set(true));

        assertThat(ran).isTrue();
        assertThat(status(stranded)).isEqualTo(SyncJobStatus.FAILED);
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
    void partialIndex_rejectsSecondActiveRowForSameConnection_atDbLevel() {
        syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.INITIAL,
                SyncJobTrigger.MANUAL,
                null));

        assertThatThrownBy(() -> syncJobRepository.saveAndFlush(new SyncJob(
                        workspace.getId(),
                        connection.getId(),
                        IntegrationKind.GITHUB,
                        SyncJobType.RECONCILIATION,
                        SyncJobTrigger.MANUAL,
                        null)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentBeginJob_exactlyOneWins_theOtherGetsConflictNotIntegrityError() throws Exception {
        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Throwable> unexpected = new CopyOnWriteArrayList<>();

        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    try {
                        barrier.await(5, TimeUnit.SECONDS);
                        syncJobService.beginJob(new SyncJobRequest(
                                workspace.getId(),
                                connection.getId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null));
                        successes.incrementAndGet();
                    } catch (SyncJobConflictException e) {
                        conflicts.incrementAndGet();
                    } catch (Throwable t) {
                        unexpected.add(t);
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(unexpected)
                .as("no DataIntegrityViolationException or other 500-class error should escape beginJob")
                .isEmpty();
        assertThat(successes.get())
                .as("exactly one concurrent trigger created a job")
                .isEqualTo(1);
        assertThat(conflicts.get())
                .as("the other concurrent trigger was absorbed as a conflict")
                .isEqualTo(1);

        long activeRows =
                syncJobRepository
                        .findByConnectionIdAndWorkspaceId(connection.getId(), workspace.getId(), Pageable.unpaged())
                        .stream()
                        .filter(j -> SyncJobStatus.ACTIVE.contains(j.getStatus()))
                        .count();
        assertThat(activeRows).isEqualTo(1);
    }

    @Test
    void adminDisconnectRefusesToCrossLifecycleBoundaryWhileSyncJobIsActive() {
        SyncJob active = syncJobService.beginJob(reconciliation()).job();

        assertThatThrownBy(() -> connectionLifecycle.disconnect(
                        connection,
                        ConnectionLifecycle.TransitionRequest.byAccount(
                                IntegrationState.UNINSTALLED,
                                "DISCONNECT",
                                "ADMIN",
                                null,
                                "disconnect-race-test",
                                "disconnect"),
                        mock(ConnectionStrategy.class)))
                .isInstanceOf(ConnectionBusyException.class)
                .hasMessageContaining("active sync job");

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(IntegrationState.ACTIVE);
        SyncJob afterFence = syncJobRepository.findById(active.getId()).orElseThrow();
        assertThat(afterFence.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        // The escape hatch, proven against real Postgres: the 409 rolls back the transition but NOT the
        // cancel request (noRollbackFor). Without this commit the admin would be told "busy" with no way
        // to make it stop — the runner picks the flag up and the retried disconnect succeeds.
        assertThat(afterFence.isCancelRequested()).isTrue();
    }

    @Test
    void systemUninstallIsAuthoritativeAndProceedsDespiteAnActiveSyncJob() {
        // Workspace PURGE / vendor app_uninstalled state a fact: nobody is holding a retry button, and
        // erasure must never be preemptable by a background reconcile. These go through transition(),
        // which is deliberately unfenced.
        SyncJob active = activeJob();

        connectionLifecycle.transition(
                connection,
                new ConnectionLifecycle.TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "WORKSPACE_PURGED",
                        "SYSTEM",
                        "workspace-purge",
                        "purge-with-active-job",
                        "Cascade from workspace PURGE"));

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
        // The job is left to fail on its own terms rather than blocking the erasure.
        assertThat(syncJobRepository.findById(active.getId()).orElseThrow().getStatus())
                .isEqualTo(SyncJobStatus.PENDING);
    }

    private SyncJob activeJob() {
        return syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
    }

    @Test
    @Transactional
    void terminalTransition_isCompareAndSet_andPersistsProgressJson() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId())).isEqualTo(1);

        int completed = syncJobRepository.completeActiveJob(
                job.getId(),
                SyncJobStatus.SUCCEEDED_WITH_WARNINGS,
                null,
                3,
                5,
                Map.of("warnings", 1),
                SyncJobStatus.ACTIVE);

        assertThat(completed).isEqualTo(1);
        SyncJob persisted = syncJobRepository.findById(job.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(persisted.getProgress()).containsEntry("warnings", 1);
        assertThat(syncJobRepository.completeActiveJob(
                        job.getId(), SyncJobStatus.FAILED, "late writer", 0, 5, Map.of(), SyncJobStatus.ACTIVE))
                .isZero();
        assertThat(syncJobRepository.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
    }

    /**
     * The runner owns its outcome, enforced at the SQL layer: {@code completeActiveJob} must not filter
     * on {@code cancel_requested}, so a body that finished its work still records SUCCEEDED even though
     * a cancel request committed (from another replica, or from shutdown) while it was finishing. An
     * {@code AND j.cancelRequested = false} guard would instead turn this row CANCELLED and hide a real
     * success from {@code lastSuccessfulJob}.
     */
    @Test
    @Transactional
    void terminalTransition_ignoresACancelRequestTheRunnerNeverHonored() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId())).isEqualTo(1);
        assertThat(syncJobRepository.markCancelRequested(job.getId(), SyncJobStatus.ACTIVE))
                .isEqualTo(1);

        int completed = syncJobRepository.completeActiveJob(
                job.getId(), SyncJobStatus.SUCCEEDED, null, 10, 10, Map.of(), SyncJobStatus.ACTIVE);

        assertThat(completed).isEqualTo(1);
        SyncJob persisted = syncJobRepository.findById(job.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(persisted.isCancelRequested()).isTrue();
    }

    /**
     * The compare-and-set invariant, isolated against real Postgres: once a row is terminal a stale/late
     * completion — a second replica or a delayed executor firing its terminal write after the job
     * already finished — must be a no-op, never an overwrite. {@code completeActiveJob}'s
     * {@code status IN :activeStatuses} clause enforces this; without it the late {@code completeActiveJob}
     * below returns 1 and stamps FAILED over the SUCCEEDED row.
     */
    @Test
    @Transactional
    void lateCompletion_cannotOverwriteAlreadyTerminalRow() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId())).isEqualTo(1);

        // The real winner completes the row.
        assertThat(syncJobRepository.completeActiveJob(
                        job.getId(), SyncJobStatus.SUCCEEDED, null, 8, 8, Map.of(), SyncJobStatus.ACTIVE))
                .isEqualTo(1);

        // A stale/late writer tries to complete the same row again — it must not match, and must not
        // rewrite the terminal outcome.
        int lateWrite = syncJobRepository.completeActiveJob(
                job.getId(),
                SyncJobStatus.FAILED,
                "stale late completion",
                0,
                8,
                Map.of("late", true),
                SyncJobStatus.ACTIVE);

        assertThat(lateWrite)
                .as("a late completion must not match an already-terminal row")
                .isZero();
        SyncJob persisted = syncJobRepository.findById(job.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(persisted.getErrorSummary()).isNull();
        assertThat(persisted.getItemsProcessed()).isEqualTo(8);
    }

    @Test
    @Transactional
    void reaperUpdate_rechecksLeaseAfterSelectingCandidate() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId())).isEqualTo(1);
        jdbcTemplate.update("UPDATE sync_job SET heartbeat_at = now() - interval '1 hour' WHERE id = ?", job.getId());
        assertThat(syncJobRepository.findAbandoned(900))
                .extracting(SyncJob::getId)
                .contains(job.getId());

        jdbcTemplate.update("UPDATE sync_job SET heartbeat_at = now() WHERE id = ?", job.getId());

        assertThat(syncJobRepository.markAbandoned(job.getId(), "stale", 900)).isZero();
        assertThat(syncJobRepository.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(SyncJobStatus.RUNNING);
    }
}
