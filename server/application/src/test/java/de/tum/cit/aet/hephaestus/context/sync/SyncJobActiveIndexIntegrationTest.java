package de.tum.cit.aet.hephaestus.context.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncJobDTO;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
    private static final UUID HOLD = UUID.randomUUID();

    @Autowired
    private SyncJobService syncJobService;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    @FixtureSql.Rows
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
        ProviderUser owner = persistUser("sync-index-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "sync-index-ws-" + System.nanoTime(),
                "Sync Active Index Test",
                "sync-index-org",
                AccountType.ORG,
                owner);
        connection = connectionRepository.save(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(200L, null)));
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

    private SyncJob request(SyncJobRequest request) {
        return fixtureSql.asCaller(requests).request(request, null).orElseThrow();
    }

    private SyncJobService.Started claim(SyncJob job) {
        return fixtureSql.read(
                jdbc -> Objects.requireNonNull(syncJobService.claim(job.getWorkspaceId(), job.getId(), 1L)));
    }

    private SyncJobStatus status(SyncJob started) {
        return fixtureSql
                .asCaller(syncJobRepository)
                .findById(started.getId())
                .orElseThrow()
                .getStatus();
    }

    @Test
    void shouldPageHistoryByJobIdWhenTwoJobsHaveTheSameCreationTime() {
        var first = request(reconciliation());
        syncJobService.runClaimed(claim(first), handle -> {});
        var second = request(reconciliation());
        jdbcTemplate.update(
                "UPDATE sync_job SET created_at = now() WHERE workspace_id = ? AND connection_id = ?",
                workspace.getId(),
                connection.getId());

        var page = PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        var latest = syncStatusService.getJobs(workspace.getId(), connection.getId(), page);
        assertThat(latest.getTotalElements()).isEqualTo(2);
        assertThat(latest.getContent()).extracting(SyncJobDTO::id).containsExactly(second.getId());
        assertThat(syncStatusService
                        .getJobs(workspace.getId(), connection.getId(), page.next())
                        .getContent())
                .extracting(SyncJobDTO::id)
                .containsExactly(first.getId());

        transactions.executeWithoutResult(
                status -> assertThat(syncJobRepository.pruneOldJobs(workspace.getId(), connection.getId(), 1))
                        .isEqualTo(1));
        assertThat(syncJobRepository.findById(first.getId())).isEmpty();
        assertThat(status(second)).isEqualTo(SyncJobStatus.PENDING);
    }

    @Test
    void shouldRequireTheJobTransactionToHoldTheConnection() {
        assertThatThrownBy(() -> syncConnections.holdForSync(workspace.getId(), connection.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldRejectAnotherWorkspacesConnectionAtAdmissionAndAtTheForeignKey() {
        var other = createWorkspace(
                "other-sync-" + System.nanoTime(),
                "Other sync workspace",
                "other-sync-org",
                AccountType.ORG,
                persistUser("other-sync-owner-" + System.nanoTime()));
        var stranded = request(reconciliation());
        jdbcTemplate.update(
                "UPDATE sync_job SET created_at = now() - interval '3 minutes' WHERE id = ?", stranded.getId());
        var request = new SyncJobRequest(
                other.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);

        assertThat(syncConnections.findForSync(other.getId(), connection.getId()))
                .isEmpty();
        assertThatThrownBy(() -> request(request)).isInstanceOf(EntityNotFoundException.class);
        assertThat(status(stranded)).isEqualTo(SyncJobStatus.PENDING);

        // Updating the existing row avoids a second active job that could fail on the unique index instead.
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE sync_job SET workspace_id = ? WHERE id = ?", other.getId(), stranded.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_sync_job_connection_workspace");
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldReadTheCurrentStateUnderLockEvenWhenTheActiveEntityIsAlreadyManaged() {
        connectionRepository.flush();
        var managed = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(managed.getState()).isEqualTo(ConnectionState.ACTIVE);
        jdbcTemplate.update(
                "UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                connection.getId());

        assertThatThrownBy(() -> request(reconciliation()))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessageContaining("DISCONNECTED");
    }

    @Test
    void shouldRefuseAdmissionWhenDisconnectCommitsWhileTheJobWaits() throws Exception {
        var disconnect = HeldTransaction.holdIn(
                transactions,
                jdbcTemplate,
                () -> jdbcTemplate.update(
                        "UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ? AND id = ?",
                        workspace.getId(),
                        connection.getId()));
        assertAdmissionWaitsAndFails(disconnect, "DISCONNECTED");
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
        var admission = CompletableFuture.supplyAsync(() -> request(reconciliation()));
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
    void shouldKeepTheSameRequestWhileAMigrationBlocksItsClaim() throws Exception {
        var reserved = request(reconciliation());
        try (var _ = RunningMigration.start(dataSource)) {
            var blocked = transactions.execute(
                    status -> syncJobService.claim(reserved.getWorkspaceId(), reserved.getId(), 1L));
            assertThat(blocked).isNull();
            assertThat(status(reserved)).isEqualTo(SyncJobStatus.PENDING);
            assertThatThrownBy(() -> request(reconciliation())).isInstanceOf(MaintenanceInProgressException.class);
        }
        syncJobService.runClaimed(claim(reserved), handle -> {});
        assertThat(status(reserved)).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    @Test
    void shouldCountOnlyASuccessfulSyncAsARead() {
        var since = Instant.EPOCH;
        syncJobService.runClaimed(claim(request(reconciliation())), handle -> {
            throw new IllegalStateException("provider error");
        });
        syncJobService.runClaimed(claim(request(reconciliation())), SyncJobHandle::reportCancelled);
        assertThat(hasReadSince(since)).isFalse();

        syncJobService.runClaimed(claim(request(reconciliation())), handle -> {});
        assertThat(hasReadSince(since)).isTrue();
        assertThat(hasReadSince(Instant.now().plusSeconds(60))).isFalse();
    }

    private boolean hasReadSince(Instant since) {
        return syncJobRepository.hasReadSince(
                workspace.getId(), connection.getId(), SyncJobType.RECONCILIATION, since, SyncJobStatus.SUCCESSFUL);
    }

    /** A sync that ran keeps its success when its progress and its outcome had to wait for a table lock. */
    @UnboundEntryPoint
    @Test
    void shouldRecordASuccessThatATableLockKeptFromBeingWrittenAsASuccess() throws Exception {
        var started = request(reconciliation());

        // A migration takes this lock as the owner of the table. The application role never names all workspaces.
        var owner = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc().getDataSource());
        try (java.sql.Connection ddl = owner.getConnection();
                var statement = ddl.createStatement()) {
            ddl.setAutoCommit(false);
            try {
                fixtureSql.asCaller(syncJobService).runClaimed(claim(started), handle -> {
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
                                    started.getId()))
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
    void concurrentRequests_exactlyOneWins_theOtherGetsConflictNotIntegrityError() throws Exception {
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
                        request(new SyncJobRequest(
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
                .as("no DataIntegrityViolationException or other 500-class error should escape admission")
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

    /** Another replica runs the job, so only its row can tell that replica to stop. */
    @Test
    void shouldCloseTheActiveJobAndLeaveARequestToStopWhenItsConnectionEnds() {
        SyncJob active = activeJob();
        transactions.executeWithoutResult(
                status -> assertThat(syncJobRepository.markRunning(active.getId(), HOLD, active.getWorkspaceId()))
                        .isOne());

        ConnectionFixtures.end(connectionLifecycle, connection);

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        SyncJob closed = syncJobRepository.findById(active.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(closed.getFinishedAt()).isNotNull();
        assertThat(closed.getErrorSummary()).isEqualTo(SyncJobService.CONNECTION_ENDED);
        assertThat(syncJobRepository.findCancelFlags(List.of(active.getId()), active.getWorkspaceId()))
                .singleElement()
                .satisfies(flag -> assertThat(flag.isCancelRequested()).isTrue());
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
    @Transactional("fixtureTransactionManager")
    void terminalTransition_isCompareAndSet_andPersistsProgressJson() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId(), HOLD, job.getWorkspaceId()))
                .isEqualTo(1);

        int completed = syncJobRepository.completeActiveJob(
                job.getId(),
                HOLD,
                SyncJobStatus.SUCCEEDED_WITH_WARNINGS,
                null,
                3,
                5,
                Map.of("warnings", 1),
                SyncJobStatus.ACTIVE,
                job.getWorkspaceId());

        assertThat(completed).isEqualTo(1);
        SyncJob persisted = syncJobRepository.findById(job.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(persisted.getProgress()).containsEntry("warnings", 1);
        assertThat(syncJobRepository.completeActiveJob(
                        job.getId(),
                        HOLD,
                        SyncJobStatus.FAILED,
                        "late writer",
                        0,
                        5,
                        Map.of(),
                        SyncJobStatus.ACTIVE,
                        job.getWorkspaceId()))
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
    @Transactional("fixtureTransactionManager")
    void terminalTransition_ignoresACancelRequestTheRunnerNeverHonored() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId(), HOLD, job.getWorkspaceId()))
                .isEqualTo(1);
        assertThat(syncJobRepository.markCancelRequested(job.getId(), job.getWorkspaceId()))
                .isEqualTo(1);

        int completed = syncJobRepository.completeActiveJob(
                job.getId(),
                HOLD,
                SyncJobStatus.SUCCEEDED,
                null,
                10,
                10,
                Map.of(),
                SyncJobStatus.ACTIVE,
                job.getWorkspaceId());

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
    @Transactional("fixtureTransactionManager")
    void lateCompletion_cannotOverwriteAlreadyTerminalRow() {
        SyncJob job = syncJobRepository.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
        assertThat(syncJobRepository.markRunning(job.getId(), HOLD, job.getWorkspaceId()))
                .isEqualTo(1);

        // The real winner completes the row.
        assertThat(syncJobRepository.completeActiveJob(
                        job.getId(),
                        HOLD,
                        SyncJobStatus.SUCCEEDED,
                        null,
                        8,
                        8,
                        Map.of(),
                        SyncJobStatus.ACTIVE,
                        job.getWorkspaceId()))
                .isEqualTo(1);

        // A stale/late writer tries to complete the same row again — it must not match, and must not
        // rewrite the terminal outcome.
        int lateWrite = syncJobRepository.completeActiveJob(
                job.getId(),
                HOLD,
                SyncJobStatus.FAILED,
                "stale late completion",
                0,
                8,
                Map.of("late", true),
                SyncJobStatus.ACTIVE,
                job.getWorkspaceId());

        assertThat(lateWrite)
                .as("a late completion must not match an already-terminal row")
                .isZero();
        SyncJob persisted = syncJobRepository.findById(job.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(persisted.getErrorSummary()).isNull();
        assertThat(persisted.getItemsProcessed()).isEqualTo(8);
    }
}
