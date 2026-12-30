package de.tum.cit.aet.hephaestus.work.sync.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.provider.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.work.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivity;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Unit coverage for {@link SyncStatusService}: connection-health derivation across every
 * {@code ConnectionState} × job-outcome combination, the trigger idempotent-absorb path and the
 * not-ACTIVE / no-runner 409 paths.
 */
class SyncStatusServiceTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;
    /** A sibling connection in the SAME workspace — the cross-connection cancel scope check. */
    private static final long OTHER_CONNECTION_ID = 11L;

    private static final long JOB_ID = 555L;

    @Mock
    private SyncConnections syncConnections;

    @Mock
    private SyncJobService syncJobService;

    @Mock
    private SyncRuns syncRuns;

    @Mock
    private SyncJobRepository syncJobRepository;

    @Mock
    private ConnectionActivityRepository connectionActivityRepository;

    @Mock
    private AsyncTaskExecutor taskExecutor;

    @Mock
    private ConnectionSyncStateProvider githubProvider;

    @Mock
    private IntegrationSyncRunner githubRunner;

    private final SyncTargetProvider syncTargetProvider = mock(SyncTargetProvider.class);
    private SyncStatusService service;

    @BeforeEach
    void setUp() {
        lenient()
                .when(syncConnections.findForSync(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new SyncConnections.Source(
                        WORKSPACE_ID, CONNECTION_ID, IntegrationKind.GITHUB, ConnectionState.ACTIVE, "100", 1, null)));
        lenient().when(githubProvider.kind()).thenReturn(IntegrationKind.GITHUB);
        lenient().when(githubProvider.describe(any(), anyLong())).thenReturn(ConnectionSyncDetails.empty());
        lenient().when(githubProvider.resources(any(), anyLong())).thenReturn(List.of());
        lenient().when(githubRunner.kind()).thenReturn(IntegrationKind.GITHUB);

        lenient()
                .when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        anyLong(), anyLong(), any()))
                .thenReturn(Optional.empty());
        lenient()
                .when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        anyLong(), anyLong(), any()))
                .thenReturn(Optional.empty());
        lenient()
                .when(connectionActivityRepository.findByWorkspaceIdAndConnectionId(anyLong(), anyLong()))
                .thenReturn(Optional.empty());

        service = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(githubProvider),
                List.of(githubRunner),
                syncTargetProvider,
                mock(WorkReferences.class));
    }

    @Test
    void getStatus_disconnectedConnection_healthIsDisconnected() {
        when(syncConnections.findForSync(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new SyncConnections.Source(
                        WORKSPACE_ID,
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        ConnectionState.DISCONNECTED,
                        "100",
                        1,
                        null)));

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.DISCONNECTED);
    }

    @Test
    void getStatus_activeNoJobsNoResources_healthIsHealthy() {
        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.HEALTHY);
    }

    @Test
    void getStatus_activeLastFinishedJobFailed_healthIsFailed() {
        SyncJob failed = terminalJob(SyncJobStatus.FAILED);
        when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        WORKSPACE_ID, CONNECTION_ID, SyncJobStatus.TERMINAL))
                .thenReturn(Optional.of(failed));

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.FAILED);
    }

    @Test
    void getStatus_activeLastFinishedJobSucceededWithWarnings_healthIsDegraded() {
        SyncJob warned = terminalJob(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        when(syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        WORKSPACE_ID, CONNECTION_ID, SyncJobStatus.TERMINAL))
                .thenReturn(Optional.of(warned));

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.DEGRADED);
    }

    private static SyncResourceState resource(long id, @Nullable Instant lastSyncedAt, @Nullable String lastError) {
        return resource(id, lastSyncedAt, lastError, List.of());
    }

    private static SyncResourceState resource(
            long id, @Nullable Instant lastSyncedAt, @Nullable String lastError, List<SyncResourceCount> counts) {
        return new SyncResourceState(
                id,
                "owner/repo" + id,
                "repo" + id,
                SyncResourceState.Type.REPOSITORY,
                lastSyncedAt == null ? SyncResourceState.STATE_PENDING : SyncResourceState.STATE_SYNCED,
                lastSyncedAt,
                0L,
                counts,
                null,
                lastError,
                null,
                null);
    }

    /** The overview's honest headline: "3 stale · 1 never synced · 2 errored of 42". */
    @Nested
    class ResourceCountsRollup {

        private void withResources(List<SyncResourceState> resources, @Nullable Duration cadence) {
            when(githubProvider.resources(any(), anyLong())).thenReturn(resources);
            when(githubProvider.describe(any(), anyLong()))
                    .thenReturn(new ConnectionSyncDetails(null, null, cadence, null, null, false));
        }

        @Test
        void resourceNeverSynced_countsAsPending() {
            Instant fresh = Instant.now();
            withResources(
                    List.of(resource(1L, fresh, null), resource(2L, null, null), resource(3L, null, null)),
                    Duration.ofHours(1));

            var counts = service.getStatus(WORKSPACE_ID, CONNECTION_ID).resourceCounts();

            // Defined on the absence of a timestamp, not on a provider's status vocabulary — so it means
            // the same thing for a repository, a Slack channel and an Outline collection.
            assertThat(counts.pending()).isEqualTo(2L);
            assertThat(counts.total()).isEqualTo(3L);
        }

        @Test
        void lastSyncOlderThanTwiceTheCadence_countsAsStale() {
            Instant fresh = Instant.now().minus(Duration.ofMinutes(30));
            Instant old = Instant.now().minus(Duration.ofHours(5));
            withResources(List.of(resource(1L, fresh, null), resource(2L, old, null)), Duration.ofHours(1));

            var counts = service.getStatus(WORKSPACE_ID, CONNECTION_ID).resourceCounts();

            assertThat(counts.stale()).isEqualTo(1L);
        }

        @Test
        void lastSyncWithinTwiceTheCadence_isNotStale() {
            // A resource is legitimately "one cadence old" for the whole interval between two runs, so
            // flagging at 1x would show the entire fleet stale right before every scheduled sync.
            Instant justOverOneCadence = Instant.now().minus(Duration.ofMinutes(90));
            withResources(List.of(resource(1L, justOverOneCadence, null)), Duration.ofHours(1));

            assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID)
                            .resourceCounts()
                            .stale())
                    .isZero();
        }

        @Test
        void unknownCadence_declinesToJudgeStalenessRatherThanGuessing() {
            Instant ancient = Instant.now().minus(Duration.ofDays(400));
            withResources(List.of(resource(1L, ancient, null)), null);

            // Without a known cron there is no yardstick; inventing a default would either flag healthy
            // resources or hide real ones, and the UI must simply not make the claim.
            assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID)
                            .resourceCounts()
                            .stale())
                    .isZero();
        }

        @Test
        void neverSyncedResource_isPendingButNotAlsoCountedStale() {
            withResources(List.of(resource(1L, null, null)), Duration.ofHours(1));

            var counts = service.getStatus(WORKSPACE_ID, CONNECTION_ID).resourceCounts();

            // "Never synced" and "stale" are different diagnoses and the overview says both; a null
            // timestamp must not be read as infinitely old.
            assertThat(counts.pending()).isEqualTo(1L);
            assertThat(counts.stale()).isZero();
        }

        @Test
        void erroredAndStaleResource_isCountedInBothWithoutDoubleCountingTheTotal() {
            Instant old = Instant.now().minus(Duration.ofHours(5));
            withResources(List.of(resource(1L, old, "boom")), Duration.ofHours(1));

            var counts = service.getStatus(WORKSPACE_ID, CONNECTION_ID).resourceCounts();

            // The subsets deliberately overlap — they answer different questions and must never be summed.
            assertThat(counts.errored()).isEqualTo(1L);
            assertThat(counts.stale()).isEqualTo(1L);
            assertThat(counts.total()).isEqualTo(1L);
        }

        @ParameterizedTest
        @CsvSource({"90, FRESH", "150, STALE", "400, VERY_STALE"})
        void shouldJudgeEachRowAgainstTheScheduleAndCountTheSameRows(long minutes, SyncFreshness expected) {
            Instant synced = Instant.now().minus(Duration.ofMinutes(minutes));
            var classes = List.of(
                    new SyncResourceCount("issues", "Issues", 1L, synced),
                    new SyncResourceCount("commits", "Commits", 1L, null));
            withResources(List.of(resource(1L, synced, null, classes)), Duration.ofHours(1));

            var row = service.getResources(WORKSPACE_ID, CONNECTION_ID).getFirst();

            assertThat(row.freshness()).isEqualTo(expected);
            assertThat(row.counts()).extracting(SyncResourceCountDTO::freshness).containsExactly(expected, null);
            assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID)
                            .resourceCounts()
                            .stale())
                    .isEqualTo(expected == SyncFreshness.FRESH ? 0L : 1L);
        }

        @Test
        void shouldSayNeverOrUnknownInsteadOfJudgingWithoutATimeOrASchedule() {
            withResources(List.of(resource(1L, null, null), resource(2L, Instant.EPOCH, null)), null);

            assertThat(service.getResources(WORKSPACE_ID, CONNECTION_ID))
                    .extracting(SyncResourceStateDTO::freshness)
                    .containsExactly(SyncFreshness.NEVER, SyncFreshness.UNKNOWN);
            assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).freshness())
                    .isEqualTo(SyncFreshness.NEVER);
        }

        @Test
        void noResources_reportsAllZeroRatherThanFailing() {
            withResources(List.of(), Duration.ofHours(1));

            var counts = service.getStatus(WORKSPACE_ID, CONNECTION_ID).resourceCounts();

            assertThat(counts.total()).isZero();
            assertThat(counts.pending()).isZero();
            assertThat(counts.stale()).isZero();
            assertThat(counts.errored()).isZero();
        }
    }

    @Test
    void getStatus_erroredResourcePresent_healthIsDegraded() {
        when(githubProvider.resources(any(), anyLong()))
                .thenReturn(List.of(new SyncResourceState(
                        1L,
                        "owner/repo",
                        "repo",
                        SyncResourceState.Type.REPOSITORY,
                        "ERROR",
                        null,
                        null,
                        List.of(),
                        null,
                        "boom",
                        null,
                        null)));

        var status = service.getStatus(WORKSPACE_ID, CONNECTION_ID);

        assertThat(status.health()).isEqualTo(ConnectionHealth.DEGRADED);
        assertThat(status.resourceCounts().total()).isEqualTo(1L);
        assertThat(status.resourceCounts().errored()).isEqualTo(1L);
    }

    @Test
    void getStatus_vendorHealthDegraded_healthIsDegraded() {
        when(githubProvider.describe(any(), anyLong()))
                .thenReturn(new ConnectionSyncDetails(null, null, null, null, null, true));

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.DEGRADED);
    }

    @Test
    void shouldNotCallAConnectionHealthyWhileAProblemIsOpen() {
        when(syncConnections.hasProblem(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).health()).isEqualTo(ConnectionHealth.DEGRADED);
    }

    @Test
    void getStatus_noProviderRegistered_gracefullyDegradesToEmptyDetails() {
        SyncStatusService noProviders = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(),
                List.of(),
                mock(SyncTargetProvider.class),
                mock(WorkReferences.class));

        var status = noProviders.getStatus(WORKSPACE_ID, CONNECTION_ID);

        assertThat(status.health()).isEqualTo(ConnectionHealth.HEALTHY);
        assertThat(status.webhookRegistered()).isNull();
        assertThat(status.rateLimit()).isNull();
        assertThat(status.resourceCounts().total()).isZero();
    }

    @Test
    void getStatus_activityRecorded_includesLastEventProcessedAtFromActivityRepository_notProvider() {
        Instant lastEventAt = Instant.parse("2026-07-14T10:00:00Z");
        when(connectionActivityRepository.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new ConnectionActivity(CONNECTION_ID, WORKSPACE_ID, lastEventAt, "push")));

        var status = service.getStatus(WORKSPACE_ID, CONNECTION_ID);

        assertThat(status.lastEventProcessedAt()).isEqualTo(lastEventAt);
    }

    @Test
    void getStatus_noActivityRecorded_lastEventProcessedAtIsNull() {
        var status = service.getStatus(WORKSPACE_ID, CONNECTION_ID);

        assertThat(status.lastEventProcessedAt()).isNull();
    }

    // backfillSupported is what the admin UI gates its "Backfill" button on, so it must track the
    // runner's own answer rather than the connection's kind — otherwise the button and triggerSync's
    // 409 disagree.

    @Test
    void getStatus_runnerSupportsBackfill_backfillSupportedIsTrue() {
        when(githubRunner.supportsBackfill()).thenReturn(true);

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).backfillSupported())
                .isTrue();
    }

    @Test
    void getStatus_runnerDoesNotSupportBackfill_backfillSupportedIsFalse() {
        when(githubRunner.supportsBackfill()).thenReturn(false);

        assertThat(service.getStatus(WORKSPACE_ID, CONNECTION_ID).backfillSupported())
                .isFalse();
    }

    @Test
    void getStatus_noRunnerRegisteredForKind_backfillSupportedIsFalse() {
        SyncStatusService noRunners = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(githubProvider),
                List.of(),
                mock(SyncTargetProvider.class),
                mock(WorkReferences.class));

        assertThat(noRunners.getStatus(WORKSPACE_ID, CONNECTION_ID).backfillSupported())
                .isFalse();
    }

    @Test
    void triggerSync_notActiveConnection_throwsStateConflict() {
        when(syncConnections.findForSync(WORKSPACE_ID, CONNECTION_ID))
                .thenReturn(Optional.of(new SyncConnections.Source(
                        WORKSPACE_ID,
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        ConnectionState.DISCONNECTED,
                        "100",
                        1,
                        null)));

        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null))
                .isInstanceOf(SyncStateConflictException.class);
        verify(syncJobService, never()).beginJob(any());
    }

    @Test
    void triggerSync_noRunnerForKind_throwsSyncNotSupported() {
        SyncStatusService noRunners = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(githubProvider),
                List.of(),
                mock(SyncTargetProvider.class),
                mock(WorkReferences.class));

        assertThatThrownBy(() -> noRunners.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null))
                .isInstanceOf(SyncNotSupportedException.class);
    }

    @Test
    void triggerSync_backfillUnsupportedByRunner_throwsSyncNotSupported() {
        when(githubRunner.supportsBackfill()).thenReturn(false);

        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.BACKFILL, null))
                .isInstanceOf(SyncNotSupportedException.class);
    }

    @Test
    void triggerSync_initialType_throwsStateConflictAndRecordsNoJob() {
        // INITIAL is lifecycle-owned: a manual INITIAL on a mature connection would run a full sync that
        // silently skips the deletion sweep and record a bogus INITIAL/MANUAL job. Only RECONCILIATION
        // and BACKFILL are client-triggerable — reject INITIAL before any job row is begun.
        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.INITIAL, null))
                .isInstanceOf(SyncStateConflictException.class);

        verify(syncJobService, never()).beginJob(any());
    }

    @Test
    void triggerSync_newJob_dispatchesAsyncAndReturnsCreatedTrue() {
        SyncJob created = pendingJob();
        SyncJobService.Started started = new SyncJobService.Started(created, mock(SyncJobHandle.class), 1L);
        when(syncJobService.beginJob(new SyncJobRequest(
                        WORKSPACE_ID,
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        SyncJobType.RECONCILIATION,
                        SyncJobTrigger.MANUAL,
                        42L)))
                .thenReturn(started);

        SyncStatusService.TriggerOutcome outcome =
                service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, 42L);

        assertThat(outcome.created()).isTrue();
        assertThat(outcome.job().id()).isEqualTo(created.getId());
        verify(taskExecutor).execute(any());
    }

    @Test
    void shouldPermitImmediateRepositoryRecheckWhenAdminStartsConnectionSync() {
        var started = new SyncJobService.Started(pendingJob(), mock(SyncJobHandle.class), 1L);
        when(syncJobService.beginJob(any())).thenReturn(started);
        doAnswer(invocation -> {
                    Runnable body = invocation.getArgument(0);
                    body.run();
                    return null;
                })
                .when(taskExecutor)
                .execute(any());
        doAnswer(invocation -> {
                    Consumer<SyncExecutionHandle> body = invocation.getArgument(1);
                    body.accept(started.handle());
                    return true;
                })
                .when(syncJobService)
                .executeBody(eq(started), any());
        service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null);
        var order = inOrder(syncTargetProvider, githubRunner);
        order.verify(syncTargetProvider).recheckUnavailableRepositories(WORKSPACE_ID);
        order.verify(githubRunner)
                .reconcile(
                        eq(new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE_ID, "100", CONNECTION_ID)),
                        any(),
                        eq(SyncJobType.RECONCILIATION));
    }

    private ConnectionSync listener() {
        return new ConnectionSync(service);
    }

    @Test
    void shouldReadWhatTheWebhooksMissed() {
        var event = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, false, Instant.now());
        var started = new SyncJobService.Started(pendingJob(), mock(SyncJobHandle.class), 1L);
        when(syncJobService.beginJob(any(), eq(event))).thenReturn(Optional.of(started));
        when(syncJobService.executeBody(eq(started), any())).thenReturn(true);

        listener().on(event);

        verify(syncJobService)
                .beginJob(
                        new SyncJobRequest(
                                WORKSPACE_ID,
                                CONNECTION_ID,
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.LIFECYCLE,
                                null),
                        event);
        verify(syncJobService).executeBody(eq(started), any());
    }

    @Test
    void shouldLeaveTheMissedChangesOpenWhileAnotherSyncRuns() {
        when(syncJobService.beginJob(any(), any())).thenThrow(new SyncJobConflictException(pendingJob()));
        var event = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, false, Instant.now());
        var sync = listener();
        assertThatThrownBy(() -> sync.on(event)).isInstanceOf(SyncJobConflictException.class);
    }

    @Test
    void shouldLeaveTheRequestOpenWhenItsSyncNeverRan() {
        var event = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, true, Instant.now());
        when(syncJobService.beginJob(any(), eq(event)))
                .thenReturn(Optional.of(new SyncJobService.Started(pendingJob(), mock(SyncJobHandle.class), 1L)));
        when(syncJobService.executeBody(any(), any())).thenReturn(false);
        var sync = listener();
        assertThatThrownBy(() -> sync.on(event)).isInstanceOf(TaskRejectedException.class);
    }

    @Test
    void shouldLeaveTheRequestOpenWhenNoTransactionCanStart() {
        var event = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, true, Instant.now());
        when(syncJobService.beginJob(any(), eq(event))).thenThrow(new CannotCreateTransactionException("pool is full"));
        var sync = listener();
        assertThatThrownBy(() -> sync.on(event)).isInstanceOf(CannotCreateTransactionException.class);
    }

    @Test
    void shouldLimitTheReadsAfterAGapButNeverHoldBackAFirstRead() {
        var gap = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, false, Instant.now());
        var first = new ConnectionAccessRestoredEvent(
                CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, true, Instant.now());
        var started = new SyncJobService.Started(pendingJob(), mock(SyncJobHandle.class), 1L);
        when(syncJobService.beginJob(any(), any())).thenReturn(Optional.of(started));
        var sync = listener();
        var reads = new AtomicInteger();
        // Each read starts the next one before it ends, so four run at the same time.
        doAnswer(call -> {
                    int running = reads.incrementAndGet();
                    if (running < 4) sync.on(gap);
                    if (running == 4) {
                        assertThatThrownBy(() -> sync.on(gap)).isInstanceOf(TaskRejectedException.class);
                        sync.on(first);
                    }
                    return true;
                })
                .when(syncJobService)
                .executeBody(any(), any());

        sync.on(gap);
        assertThat(reads).hasValue(5);

        sync.on(gap);
        assertThat(reads).hasValue(6);
    }

    @Test
    void shouldSkipAnEarlierLifeAndANewGrantWithoutAGap() {
        listener()
                .on(new ConnectionAccessRestoredEvent(
                        CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 0, true, Instant.now()));
        listener()
                .on(new ConnectionAccessRestoredEvent(
                        CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, false, null));
        verify(syncJobService, never()).beginJob(any(), any());
    }

    @Test
    void shouldWaitForChannelConsentWhenSlackConnects() {
        var slack = mock(IntegrationSyncRunner.class);
        lenient().when(slack.kind()).thenReturn(IntegrationKind.SLACK);
        var syncs = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(),
                List.of(slack),
                syncTargetProvider,
                mock(WorkReferences.class));
        new ConnectionSync(syncs)
                .on(new ConnectionAccessRestoredEvent(
                        CONNECTION_ID, WORKSPACE_ID, IntegrationKind.SLACK, 1, true, Instant.now()));
        verify(syncJobService, never()).beginJob(any(), any());
    }

    @Test
    void shouldUseTheInstalledRunnerForAReplayedConnectionEvent() {
        var event = new ConnectionAccessRestoredEvent(
                CONNECTION_ID,
                WORKSPACE_ID,
                IntegrationKind.fromName(QuillroomWork.KIND.name()),
                1,
                true,
                Instant.now());
        var runner = mock(IntegrationSyncRunner.class);
        when(runner.kind()).thenReturn(QuillroomWork.KIND);
        var source = new SyncConnections.Source(
                WORKSPACE_ID, CONNECTION_ID, QuillroomWork.KIND, ConnectionState.ACTIVE, "team", 1, null);
        when(syncConnections.findForSync(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source));
        var syncs = new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(),
                List.of(runner),
                syncTargetProvider,
                mock(WorkReferences.class));
        when(syncRuns.continues(QuillroomWork.KIND)).thenReturn(true);

        new ConnectionSync(syncs).on(event);

        verify(syncRuns)
                .request(
                        new SyncJobRequest(
                                WORKSPACE_ID,
                                CONNECTION_ID,
                                QuillroomWork.KIND,
                                SyncJobType.INITIAL,
                                SyncJobTrigger.LIFECYCLE,
                                null),
                        event);
        verifyNoInteractions(syncJobService);
    }

    @Test
    void triggerSync_duplicateActiveJob_returnsCreatedFalseWithActiveJob() {
        SyncJob active = pendingJob();
        when(syncJobService.beginJob(new SyncJobRequest(
                        WORKSPACE_ID,
                        CONNECTION_ID,
                        IntegrationKind.GITHUB,
                        SyncJobType.RECONCILIATION,
                        SyncJobTrigger.MANUAL,
                        null)))
                .thenThrow(new SyncJobConflictException(active));

        SyncStatusService.TriggerOutcome outcome =
                service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null);

        assertThat(outcome.created()).isFalse();
        assertThat(outcome.job().id()).isEqualTo(active.getId());
        verify(taskExecutor, never()).execute(any());
    }

    @Test
    void shouldRefuseManualReconciliationWhenNewSourcesAreSyncing() {
        SyncJob active = pendingJob();
        active.setTrigger(SyncJobTrigger.SYSTEM);
        when(syncJobService.beginJob(any())).thenThrow(new SyncJobConflictException(active));

        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null))
                .isInstanceOf(SyncStateConflictException.class)
                .hasMessage("Try again when the sync for new sources finishes.");
        verify(taskExecutor, never()).execute(any());
    }

    @Test
    void triggerSync_differentTypeAlreadyRunning_throwsStateConflictNotAbsorb() {
        // A RECONCILIATION is already in flight; the caller asks for a BACKFILL. Absorbing (silently
        // returning the reconciliation) would drop the caller's request — it must be a 409, not a 200.
        when(githubRunner.supportsBackfill()).thenReturn(true);
        SyncJob reconciling = pendingJob(); // type == RECONCILIATION
        when(syncJobService.beginJob(any())).thenThrow(new SyncJobConflictException(reconciling));

        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.BACKFILL, null))
                .isInstanceOf(SyncStateConflictException.class);
        verify(taskExecutor, never()).execute(any());
    }

    @Test
    void triggerSync_executorRejectsDispatch_finalizesRowViaFailStartedAndRethrows() {
        // The job row is created synchronously, but the bounded executor is saturated and rejects the
        // async body. The row must be finalized (failStarted, so it doesn't hold the one-active slot)
        // and the TaskRejectedException must propagate so the controller maps it to 503 — not a 500.
        SyncJob created = pendingJob();
        SyncJobService.Started started = new SyncJobService.Started(created, mock(SyncJobHandle.class), 1L);
        when(syncJobService.beginJob(any())).thenReturn(started);
        doThrow(new TaskRejectedException("executor saturated"))
                .when(taskExecutor)
                .execute(any());

        assertThatThrownBy(() -> service.triggerSync(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, null))
                .isInstanceOf(TaskRejectedException.class);

        verify(syncJobService).failStarted(eq(started), any());
    }

    @Test
    @DisplayName(
            "cancelling a job that belongs to a SIBLING connection in the same workspace must 404 without cancelling")
    void cancelJob_jobBelongsToDifferentConnection_throwsEntityNotFoundAndNeverCancels() {
        // The (workspace, connection) scope check is a security control: a job id that exists and is
        // readable in this workspace, but hangs off a DIFFERENT connection, must not have its cancel
        // flag flipped through the path connection. `never(requestCancel)` is the assertion that dies
        // if the ownership `.filter(...)` is dropped — the trailing re-read would 404 regardless.
        SyncJob siblingConnectionJob = jobOnConnection(OTHER_CONNECTION_ID);
        when(syncJobRepository.findByIdAndWorkspaceId(JOB_ID, WORKSPACE_ID))
                .thenReturn(Optional.of(siblingConnectionJob));

        assertThatThrownBy(() -> service.cancelJob(WORKSPACE_ID, CONNECTION_ID, JOB_ID))
                .isInstanceOf(EntityNotFoundException.class);

        verify(syncJobService, never()).requestCancel(anyLong(), anyLong());
    }

    @Test
    @DisplayName("cancelling a job that exists but lives in another workspace must 404 without cancelling")
    void cancelJob_jobNotInWorkspace_throwsEntityNotFoundAndNeverCancels() {
        // The job row exists globally (findById would find it) but is not visible in this workspace.
        // Stubbing the unscoped findById proves the workspace predicate — not mere absence — is what
        // rejects the request: swapping findByIdAndWorkspaceId for findById makes this test go red.
        when(syncJobRepository.findByIdAndWorkspaceId(JOB_ID, WORKSPACE_ID)).thenReturn(Optional.empty());
        lenient().when(syncJobRepository.findById(JOB_ID)).thenReturn(Optional.of(jobOnConnection(CONNECTION_ID)));

        assertThatThrownBy(() -> service.cancelJob(WORKSPACE_ID, CONNECTION_ID, JOB_ID))
                .isInstanceOf(EntityNotFoundException.class);

        verify(syncJobService, never()).requestCancel(anyLong(), anyLong());
    }

    @Test
    void cancelJob_ownJobInWorkspace_requestsCancelAndReturnsRereadJob() {
        SyncJob job = jobOnConnection(CONNECTION_ID);
        SyncJob cancelled = jobOnConnection(CONNECTION_ID);
        cancelled.setCancelRequested(true);
        when(syncJobRepository.findByIdAndWorkspaceId(JOB_ID, WORKSPACE_ID))
                .thenReturn(Optional.of(job))
                .thenReturn(Optional.of(cancelled));

        SyncJobDTO dto = service.cancelJob(WORKSPACE_ID, CONNECTION_ID, JOB_ID);

        assertThat(dto.id()).isEqualTo(JOB_ID);
        assertThat(dto.cancelRequested()).isTrue();
        verify(syncJobService).requestCancel(WORKSPACE_ID, JOB_ID);
    }

    @Test
    void cancelJob_terminalJob_propagatesStateConflictFromEngine() {
        SyncJob job = jobOnConnection(CONNECTION_ID);
        when(syncJobRepository.findByIdAndWorkspaceId(JOB_ID, WORKSPACE_ID)).thenReturn(Optional.of(job));
        doThrow(new SyncStateConflictException("already terminal"))
                .when(syncJobService)
                .requestCancel(WORKSPACE_ID, JOB_ID);

        assertThatThrownBy(() -> service.cancelJob(WORKSPACE_ID, CONNECTION_ID, JOB_ID))
                .isInstanceOf(SyncStateConflictException.class);
    }

    private SyncJob terminalJob(SyncJobStatus status) {
        SyncJob job = pendingJob();
        job.setStatus(status);
        job.setFinishedAt(Instant.now());
        return job;
    }

    private SyncJob pendingJob() {
        return jobOnConnection(CONNECTION_ID);
    }

    private SyncJob jobOnConnection(long connectionId) {
        SyncJob job = new SyncJob(
                WORKSPACE_ID,
                connectionId,
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
        job.setId(JOB_ID);
        job.setCreatedAt(Instant.now());
        return job;
    }
}
