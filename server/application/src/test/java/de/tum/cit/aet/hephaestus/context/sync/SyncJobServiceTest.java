package de.tum.cit.aet.hephaestus.context.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class SyncJobServiceTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;

    @Mock
    private SyncJobRepository syncJobRepository;

    @Mock
    private SyncRunRepository syncRunRepository;

    @Mock
    private SyncConnections syncConnections;

    @Mock
    private WorkspaceSummaryQuery workspaceQueries;

    @Mock
    private TransactionTemplate transactionTemplate;

    private Workspace workspace;
    private SyncJobService service;
    private SyncRequests requests;
    private final Map<Long, SyncJob> store = new HashMap<>();
    private final AtomicLong idSequence = new AtomicLong(100L);
    private final MutableClock clock = MutableClock.atFixedInstant();

    private Optional<WorkspaceSummaryQuery.WorkspaceState> workspaceState() {
        return Optional.of(new WorkspaceSummaryQuery.WorkspaceState(
                WORKSPACE_ID,
                "test",
                workspace.getStatus().name(),
                workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE));
    }

    @BeforeEach
    void setUp() {
        // Run the TransactionTemplate callback inline (execute + executeWithoutResult).
        lenient().when(syncJobRepository.maintenanceBarrierLifted()).thenReturn(true);
        lenient().when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> callback = inv.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        lenient()
                .doAnswer(inv -> {
                    Consumer<TransactionStatus> action = inv.getArgument(0);
                    action.accept(mock(TransactionStatus.class));
                    return null;
                })
                .when(transactionTemplate)
                .executeWithoutResult(any());

        workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.resume();
        lenient().when(workspaceQueries.findStateForUpdate(WORKSPACE_ID)).thenAnswer(call -> workspaceState());
        lenient().when(workspaceQueries.findState(WORKSPACE_ID)).thenAnswer(call -> workspaceState());
        lenient()
                .when(syncConnections.holdForSync(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new SyncConnections.Source(
                        WORKSPACE_ID, CONNECTION_ID, IntegrationKind.GITHUB, ConnectionState.ACTIVE, null, 1, null)));

        lenient()
                .when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        anyLong(), anyLong(), any()))
                .thenReturn(Optional.empty());
        // In-memory "table" backing findById, so markRunning/completeJob/persistProgress (which all
        // re-fetch by id before mutating) operate on the SAME instance the test holds via Started.job().
        lenient().when(syncJobRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SyncJob job = inv.getArgument(0);
            job.setId(idSequence.incrementAndGet());
            store.put(job.getId(), job);
            return job;
        });
        lenient().when(syncJobRepository.save(any())).thenAnswer(inv -> {
            SyncJob job = inv.getArgument(0);
            store.put(job.getId(), job);
            return job;
        });
        lenient()
                .when(syncJobRepository.findByIdAndWorkspaceId(any(), anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(store.get((Long) inv.getArgument(0))));
        lenient()
                .when(syncJobRepository.markRunning(anyLong(), any(), anyLong()))
                .thenAnswer(inv -> {
                    SyncJob job = store.get((Long) inv.getArgument(0));
                    if (job == null || job.getStatus() != SyncJobStatus.PENDING) {
                        return 0;
                    }
                    job.setStatus(SyncJobStatus.RUNNING);
                    job.setHeldBy(inv.getArgument(1));
                    job.setStartedAt(Instant.now());
                    job.setHeartbeatAt(Instant.now());
                    return 1;
                });
        lenient().when(syncJobRepository.findCancelFlags(any(), anyLong())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.stream()
                    .map(store::get)
                    .filter(Objects::nonNull)
                    .map(job -> new SyncJobRepository.CancelFlagProjection() {
                        @Override
                        public Long getId() {
                            return job.getId();
                        }

                        @Override
                        public boolean isCancelRequested() {
                            return job.isCancelRequested();
                        }

                        @Override
                        public @Nullable UUID getHeldBy() {
                            return job.getHeldBy();
                        }
                    })
                    .toList();
        });
        // In-memory stand-in for the terminal write. Its compare-and-set semantics (a late writer cannot
        // overwrite an already-terminal row) are proven against real Postgres in
        // SyncJobActiveIndexIntegrationTest, not here — this fake only needs to update the shared store so
        // the service-orchestration assertions in this file can read the resulting status back.
        lenient()
                .when(syncJobRepository.completeActiveJob(
                        anyLong(), any(), any(), any(), any(), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    SyncJob job = store.get((Long) inv.getArgument(0));
                    if (job == null || !SyncJobStatus.ACTIVE.contains(job.getStatus())) {
                        return 0;
                    }
                    job.setStatus(inv.getArgument(2));
                    job.setFinishedAt(Instant.now());
                    job.setErrorSummary(inv.getArgument(3));
                    job.setItemsProcessed(inv.getArgument(4));
                    job.setItemsTotal(inv.getArgument(5));
                    Map<String, Object> progress = inv.getArgument(6);
                    if (!progress.isEmpty()) {
                        job.setProgress(progress);
                    }
                    return 1;
                });

        lenient()
                .when(syncJobRepository.recordProgress(anyLong(), any(), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    SyncJob job = store.get((Long) inv.getArgument(0));
                    if (job == null || !Objects.equals(job.getHeldBy(), inv.getArgument(1))) return 0;
                    job.setItemsProcessed(inv.getArgument(2));
                    job.setItemsTotal(inv.getArgument(3));
                    job.setProgress(inv.getArgument(4));
                    return 1;
                });

        requests = new SyncRequests(syncJobRepository, syncConnections, workspaceQueries, transactionTemplate, mock());
        service = new SyncJobService(
                syncJobRepository, syncRunRepository, syncConnections, requests, transactionTemplate, clock);
    }

    private SyncJob newJob(long id, SyncJobStatus status) {
        SyncJob job = new SyncJob(
                WORKSPACE_ID, CONNECTION_ID, IntegrationKind.GITHUB, SyncJobType.INITIAL, SyncJobTrigger.MANUAL, null);
        job.setId(id);
        job.setStatus(status);
        return job;
    }

    @Test
    void request_connectionAlreadyHasActiveJob_throwsConflictCarryingThatJob() {
        SyncJob active = newJob(5L, SyncJobStatus.RUNNING);
        when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        WORKSPACE_ID, CONNECTION_ID, SyncJobStatus.ACTIVE))
                .thenReturn(Optional.of(active));

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(SyncJobConflictException.class)
                .satisfies(e ->
                        assertThat(((SyncJobConflictException) e).activeJob()).isSameAs(active));

        verify(syncJobRepository, never()).saveAndFlush(any());
    }

    @Test
    void request_connectionNotActive_rejectsBeforeCreatingJob() {
        when(syncConnections.holdForSync(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new SyncConnections.Source(
                        WORKSPACE_ID,
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        ConnectionState.DISCONNECTED,
                        null,
                        1,
                        null)));

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessageContaining("DISCONNECTED");

        verify(syncJobRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectTheJobWhileTheConnectionIsPaused() {
        when(syncConnections.paused(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessageContaining("while it is paused");

        verify(syncJobRepository, never()).saveAndFlush(any());
    }

    @Test
    void request_workspaceNotActive_rejectsBeforeLockingConnection() {
        WorkspaceStatusFixture.markPurged(workspace);

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessageContaining("PURGED");

        verify(syncConnections, never()).holdForSync(anyLong(), anyLong());
        verify(syncJobRepository, never()).saveAndFlush(any());
    }

    @Test
    void request_partialIndexRace_translatesDataIntegrityViolationToConflict() {
        SyncJob raced = newJob(6L, SyncJobStatus.PENDING);
        // First read (before insert attempt): no active job visible yet.
        // Second read (after the constraint violation): the concurrent winner is now visible.
        when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        WORKSPACE_ID, CONNECTION_ID, SyncJobStatus.ACTIVE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(raced));
        // doThrow(...).when(mock) — NOT when(mock.method()).thenThrow(...) — because the latter's argument
        // expression (`saveAndFlush(any())`) is a real invocation that would run the setUp() answer stub
        // (with a null dummy argument) before this line even finishes evaluating, NPE-ing on job.getId().
        doThrow(new DataIntegrityViolationException("ux_sync_job_active"))
                .when(syncJobRepository)
                .saveAndFlush(any());

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(SyncJobConflictException.class)
                .satisfies(e ->
                        assertThat(((SyncJobConflictException) e).activeJob()).isSameAs(raced));
    }

    @Test
    void request_partialIndexRace_reQueriesInFreshTxAndRethrowsWhenNoWinnerVisible() {
        // A DataIntegrityViolation whose fresh-tx re-read still shows NO active row is a genuine
        // integrity error, not a lost race — it must propagate rather than be masked as a 409-absorb.
        when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        WORKSPACE_ID, CONNECTION_ID, SyncJobStatus.ACTIVE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        doThrow(new DataIntegrityViolationException("ux_sync_job_active"))
                .when(syncJobRepository)
                .saveAndFlush(any());

        assertThatThrownBy(() -> requests.request(defaultRequest(), null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void runClaimed_normalReturn_marksSucceeded() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            SyncRunFence.requireSource(
                    WORKSPACE_ID, new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITHUB, 1, 7));
            assertThatThrownBy(() -> SyncRunFence.requireSource(
                            WORKSPACE_ID, new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITHUB, 3, 7)))
                    .isInstanceOf(ConnectionEndedException.class);
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(started.job().getFinishedAt()).isNotNull();
        verify(syncJobRepository).pruneOldJobs(WORKSPACE_ID, CONNECTION_ID, 50);
    }

    @Test
    void stop_requestsCooperativeCancellationWithoutInterruptingTheRunner() throws Exception {
        SyncJobService.Started started = claimTestJob();
        CountDownLatch bodyEntered = new CountDownLatch(1);
        CountDownLatch stopRequested = new CountDownLatch(1);
        AtomicBoolean interruptFlagSeen = new AtomicBoolean();
        AtomicBoolean cancellationObserved = new AtomicBoolean();
        service.start();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = executor.submit(() -> service.runClaimed(started, handle -> {
                bodyEntered.countDown();
                try {
                    assertThat(stopRequested.await(2, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("runner was interrupted", e);
                }
                cancellationObserved.set(handle.isCancellationRequested());
                interruptFlagSeen.set(Thread.currentThread().isInterrupted());
                handle.reportCancelled();
            }));
            assertThat(bodyEntered.await(2, TimeUnit.SECONDS)).isTrue();

            service.stop();
            stopRequested.countDown();

            running.get(2, TimeUnit.SECONDS);
        }

        assertThat(cancellationObserved).isTrue();
        assertThat(interruptFlagSeen)
                .as("stop() must not interrupt the runner thread")
                .isFalse();
        verify(syncRunRepository)
                .release(
                        started.job().getId(),
                        Objects.requireNonNull(started.handle().hold()),
                        WORKSPACE_ID);
        verify(syncJobRepository, never()).markCancelRequested(started.job().getId(), WORKSPACE_ID);
    }

    @Test
    void stop_racingABodyThatAlreadyFinishedItsWork_marksSucceededNotCancelled() throws Exception {
        // The deploy-time interleaving: the body returns normally, and stop() fires while the job is
        // still registered (deregistration happens in runClaimed's finally). The canceller must not be
        // able to stamp CANCELLED over a sync that did all of its work and advanced its watermarks —
        // that would also hide it from lastSuccessfulJob.
        SyncJobService.Started started = claimTestJob();
        CountDownLatch bodyReturning = new CountDownLatch(1);
        CountDownLatch stopFired = new CountDownLatch(1);
        service.start();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = executor.submit(() -> service.runClaimed(started, handle -> {
                // Body completed its work; hand control to stop() before runClaimed maps the outcome.
                bodyReturning.countDown();
                try {
                    assertThat(stopFired.await(2, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            assertThat(bodyReturning.await(2, TimeUnit.SECONDS)).isTrue();

            service.stop();
            stopFired.countDown();

            running.get(2, TimeUnit.SECONDS);
        }

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(started.handle().cancelledReported())
                .as("only the runner may report that it aborted")
                .isFalse();
    }

    @Test
    void runClaimed_shutdownBeganBeforeBodyStarted_releasesWithoutRunningIt() {
        SyncJobService.Started started = claimTestJob();
        AtomicBoolean bodyInvoked = new AtomicBoolean();
        service.stop();

        service.runClaimed(started, handle -> bodyInvoked.set(true));

        assertThat(bodyInvoked).isFalse();
        verify(syncRunRepository)
                .release(
                        started.job().getId(),
                        Objects.requireNonNull(started.handle().hold()),
                        WORKSPACE_ID);
    }

    @Test
    void shouldStopTheRunnerOfThisServerAtOnceWhenItsConnectionEnds() {
        SyncJobService.Started started = claimTestJob();
        when(syncJobRepository.closeActiveJob(WORKSPACE_ID, CONNECTION_ID, SyncJobService.CONNECTION_ENDED))
                .thenReturn(Optional.of(started.job().getId()));

        service.runClaimed(started, handle -> {
            when(syncConnections.findForSync(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(Optional.of(new SyncConnections.Source(
                            WORKSPACE_ID,
                            CONNECTION_ID,
                            IntegrationKind.GITHUB,
                            ConnectionState.DISCONNECTED,
                            null,
                            2,
                            null)));
            service.onConnectionEnded(new ConnectionLifecycleEvent.Deactivated(
                    CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 2, true));
            assertThat(handle.isCancellationRequested()).isTrue();
        });
    }

    @Test
    void runClaimed_cancellationObservedByRunner_marksCancelled() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            started.handle().refreshCancellation(true);
            assertThat(handle.isCancellationRequested()).isTrue();
            handle.reportCancelled();
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
    }

    @Test
    void runClaimed_cancellationSeenButBodyReturnsWithoutReporting_marksSucceeded() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            started.handle().refreshCancellation(true);
            assertThat(handle.isCancellationRequested()).isTrue();
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    /**
     * Interleaving A — the body wins the race: a cancel request commits (from another replica, or from
     * {@link SyncJobService#stop()}) while the body is finishing, and the body returns normally without
     * ever observing it. The work is done and the watermarks are advanced, so the outcome is SUCCEEDED:
     * recording CANCELLED here would hide a real success from {@code lastSuccessfulJob}.
     */
    @Test
    void runClaimed_cancelRequestCommittedWhileBodyReturnedNormally_staysSucceeded() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            // Another replica flips the durable flag mid-body; this runner never polls it.
            started.job().setCancelRequested(true);
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    /**
     * Interleaving B — the cancel wins the race: the same durable flag is committed, but this time the
     * body observes it and aborts. The runner's own report is what makes it CANCELLED, so the
     * cross-replica cancel path still works end to end.
     */
    @Test
    void runClaimed_cancelRequestCommittedAndBodyAborted_recordsCancelled() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            started.job().setCancelRequested(true);
            handle.refreshCancellation(true);
            assertThat(handle.isCancellationRequested()).isTrue();
            handle.reportCancelled();
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
    }

    @Test
    void runClaimed_runnerReportsWarnings_marksSucceededWithWarnings() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, SyncJobHandle::reportWarnings);

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
    }

    @Test
    void shouldRetainFirstWarningAfterLaterProgressAndWarnings() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            handle.reportWarnings(SyncProgress.of(SyncPhase.CONNECTION, "Token rotation did not complete."));
            handle.progress(4, 12, SyncProgress.of(SyncPhase.PULL_REQUESTS, "Pull requests synced."));
            handle.reportWarnings(SyncProgress.of(SyncPhase.TEAMS, "Team sync did not complete."));
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(started.job().getErrorSummary()).isNull();
        assertThat(started.job().getItemsProcessed()).isEqualTo(4);
        assertThat(started.job().getItemsTotal()).isEqualTo(12);
        assertThat(started.job().getProgress())
                .containsEntry("phase", "connection")
                .containsEntry("currentStep", "Token rotation did not complete.");
    }

    @Test
    void shouldKeepFailureAndLastProgressWhenAWarningPrecedesTheException() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            handle.reportWarnings(SyncProgress.of(SyncPhase.CONNECTION, "Token rotation did not complete."));
            handle.progress(4, 12, SyncProgress.of(SyncPhase.PULL_REQUESTS, "Pull requests syncing."));
            throw new IllegalStateException("The repository request failed.");
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(started.job().getErrorSummary()).contains("The repository request failed.");
        assertThat(started.job().getProgress()).containsEntry("currentStep", "Pull requests syncing.");
    }

    @Test
    void shouldKeepCancellationAndLastProgressWhenAWarningPrecedesCancellation() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            handle.reportWarnings(SyncProgress.of(SyncPhase.CONNECTION, "Token rotation did not complete."));
            handle.progress(4, 12, SyncProgress.of(SyncPhase.PULL_REQUESTS, "Pull requests syncing."));
            handle.reportCancelled();
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(started.job().getErrorSummary()).isNull();
        assertThat(started.job().getProgress()).containsEntry("currentStep", "Pull requests syncing.");
    }

    @Test
    void runClaimed_bodyThrows_marksFailedWithTruncatedErrorSummary() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            throw new RuntimeException("boom");
        });

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(started.job().getErrorSummary()).contains("RuntimeException").contains("boom");
    }

    @Test
    void runClaimed_progressReportedInBody_isFlushedOnTerminalWrite() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(
                started, handle -> handle.progress(4, 12, SyncProgress.of(SyncPhase.PULL_REQUESTS, "pull-requests")));

        assertThat(started.job().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(started.job().getItemsProcessed()).isEqualTo(4);
        assertThat(started.job().getItemsTotal()).isEqualTo(12);
        assertThat(started.job().getProgress()).containsEntry("currentStep", "pull-requests");
    }

    // The "a late/terminal write cannot resurrect or overwrite an already-terminal row" invariant is a
    // database compare-and-set guarantee (markRunning's `status = 'PENDING'` and completeActiveJob's
    // `status IN :activeStatuses` clauses). Proving it here would only exercise the in-memory fakes that
    // mirror those clauses, so it lives at the integration tier against real Postgres instead —
    // SyncJobActiveIndexIntegrationTest#lateCompletion_cannotOverwriteAlreadyTerminalRow and
    // #terminalTransition_isCompareAndSet_andPersistsProgressJson.

    /**
     * The trailing flush, end to end. A runner that reports a phase boundary and then goes quiet for
     * minutes must not leave the row showing the state before it — the sweep is what lands that last
     * suppressed update while the runner is still busy.
     */
    @Test
    void flushBufferedProgress_runningJobWithSuppressedUpdate_persistsItWhileTheBodyIsStillBusy() throws Exception {
        SyncJobService.Started started = claimTestJob();
        CountDownLatch reported = new CountDownLatch(1);
        CountDownLatch releaseBody = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            executor.execute(() -> service.runClaimed(started, handle -> {
                handle.progress(1, 10, SyncProgress.of(SyncPhase.ISSUES, "written"));
                // Throttled — buffered only. The runner then goes quiet, as it would while grinding
                // through a slow phase.
                handle.progress(7, 10, SyncProgress.of(SyncPhase.ISSUES, "suppressed"));
                reported.countDown();
                try {
                    releaseBody.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(reported.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(started.job().getItemsProcessed()).isEqualTo(1);

            // Advance past the throttle window instead of sleeping: the handle reads the same injected
            // clock, so the buffered "suppressed" update is now due for the trailing flush.
            clock.advance(
                    Duration.ofSeconds(SyncJobHandle.MIN_WRITE_INTERVAL_SECONDS).plusMillis(200));
            service.flushBufferedProgress();

            assertThat(started.job().getItemsProcessed()).isEqualTo(7);
            assertThat(started.job().getProgress()).containsEntry(SyncProgress.KEY_CURRENT_STEP, "suppressed");

            releaseBody.countDown();
        }
    }

    @Test
    void shouldRefreshEachWorkspaceInItsOwnTransactionScope() {
        var first = claimTestJob();
        var job = new SyncJob(2L, 3L, IntegrationKind.GITHUB, SyncJobType.INITIAL, SyncJobTrigger.MANUAL, null);
        job.setId(100L);
        job.setStatus(SyncJobStatus.PENDING);
        store.put(job.getId(), job);
        var second = Objects.requireNonNull(service.claim(job.getWorkspaceId(), job.getId(), 1L));
        var visited = new HashSet<Long>();
        when(syncJobRepository.touchHeartbeat(any(), anyLong())).thenAnswer(call -> {
            long workspace = call.getArgument(1);
            assertThat(OrganizationJobs.currentWorkspace()).contains(workspace);
            visited.add(workspace);
            return 1;
        });
        service.runClaimed(first, one -> service.runClaimed(second, two -> service.refreshLeases()));
        assertThat(visited).containsExactlyInAnyOrder(WORKSPACE_ID, job.getWorkspaceId());
        verify(syncJobRepository).findCancelFlags(List.of(first.job().getId()), WORKSPACE_ID);
        verify(syncJobRepository).findCancelFlags(List.of(job.getId()), job.getWorkspaceId());
    }

    @Test
    void refreshLeases_touchesHeartbeatAndRefreshesRegisteredHandlesCancelFlag() {
        SyncJobService.Started started = claimTestJob();
        // A handle is registered in the in-JVM registry only while runClaimed is running, so drive the
        // heartbeat pass from inside the body — the one moment a genuinely-RUNNING job's lease exists.
        service.runClaimed(started, handle -> {
            started.job().setCancelRequested(true);
            service.refreshLeases();
        });

        verify(syncJobRepository)
                .touchHeartbeat(List.of(Objects.requireNonNull(started.handle().hold())), WORKSPACE_ID);
        assertThat(started.handle().isCancellationRequested()).isTrue();
    }

    @Test
    void shouldStopTheRunnerWhenAnotherServerHoldsItsJob() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            started.job().setHeldBy(UUID.randomUUID());
            service.refreshLeases();

            assertThat(handle.isCancellationRequested()).isTrue();
        });
    }

    @Test
    void refreshLeases_staleFalseNeverClearsCancellation() {
        SyncJobService.Started started = claimTestJob();

        service.runClaimed(started, handle -> {
            handle.refreshCancellation(true);

            service.refreshLeases();

            assertThat(handle.isCancellationRequested()).isTrue();
        });
    }

    @Test
    void refreshLeases_noActiveHandles_skipsWithoutTouchingRepository() {
        service.refreshLeases();

        verify(syncJobRepository, never()).touchHeartbeat(any(), anyLong());
    }

    @Test
    void requestCancel_pendingJob_flipsFlagViaTargetedUpdateWithoutTouchingAnyHandle() {
        SyncJob pending = requests.request(defaultRequest(), null).orElseThrow();
        long jobId = pending.getId();
        when(syncJobRepository.findByIdAndWorkspaceId(jobId, WORKSPACE_ID)).thenReturn(Optional.of(pending));
        when(syncJobRepository.markCancelRequested(jobId, WORKSPACE_ID)).thenReturn(1);

        service.requestCancel(WORKSPACE_ID, jobId);

        verify(syncJobRepository).markCancelRequested(jobId, WORKSPACE_ID);
        assertThat(service.runsHere(jobId)).isFalse();
    }

    @Test
    void requestCancel_runningJob_refreshesRegisteredLocalHandleImmediately() {
        SyncJobService.Started started = claimTestJob();
        long jobId = started.job().getId();
        when(syncJobRepository.findByIdAndWorkspaceId(jobId, WORKSPACE_ID)).thenReturn(Optional.of(started.job()));
        when(syncJobRepository.markCancelRequested(jobId, WORKSPACE_ID)).thenReturn(1);

        // The handle is registered only while runClaimed runs; issue the cancel from inside the body so it
        // lands on the same JVM that's executing the job and the local handle refreshes without the sweep.
        service.runClaimed(started, handle -> {
            service.requestCancel(WORKSPACE_ID, jobId);
            assertThat(handle.isCancellationRequested()).isTrue();
        });
    }

    @Test
    void requestCancel_terminalJob_throwsStateConflict() {
        SyncJob terminal = newJob(9L, SyncJobStatus.SUCCEEDED);
        when(syncJobRepository.findByIdAndWorkspaceId(9L, WORKSPACE_ID)).thenReturn(Optional.of(terminal));

        assertThatThrownBy(() -> service.requestCancel(WORKSPACE_ID, 9L))
                .isInstanceOf(SyncStateConflictException.class);
    }

    @Test
    void requestCancel_unknownJob_throwsEntityNotFound() {
        when(syncJobRepository.findByIdAndWorkspaceId(999L, WORKSPACE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requestCancel(WORKSPACE_ID, 999L)).isInstanceOf(EntityNotFoundException.class);
    }

    private SyncJobService.Started claimTestJob() {
        var job = requests.request(defaultRequest(), null).orElseThrow();
        return Objects.requireNonNull(service.claim(WORKSPACE_ID, job.getId(), 1L));
    }

    private static SyncJobRequest defaultRequest() {
        return new SyncJobRequest(
                WORKSPACE_ID, CONNECTION_ID, IntegrationKind.GITHUB, SyncJobType.INITIAL, SyncJobTrigger.MANUAL, null);
    }
}
