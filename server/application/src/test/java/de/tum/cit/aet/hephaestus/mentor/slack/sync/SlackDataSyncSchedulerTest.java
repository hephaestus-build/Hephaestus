package de.tum.cit.aet.hephaestus.mentor.slack.sync;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.NO_MESSAGE_USE;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

@Tag("unit")
class SlackDataSyncSchedulerTest extends BaseUnitTest {

    private static final long WS = 42L;
    private static final long CONNECTION_ID = 7L;
    private static final long OTHER_WS = 43L;
    private static final long OTHER_CONNECTION_ID = 8L;

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackChannelMetadataRefresher metadataRefresher;

    @Mock
    private SlackChannelHistorySyncService historySyncService;

    @Mock
    private MessageTeams connections;

    @Mock
    private SyncJobService syncJobService;

    @Mock
    private AgentRuns runs;

    private SlackDataSyncScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new SlackDataSyncScheduler(
                monitoredChannelRepository,
                metadataRefresher,
                historySyncService,
                connections,
                syncJobService,
                new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 5, true, 10),
                runs,
                inlineExecutor());
    }

    /**
     * Runs submitted tasks on the calling thread. The activation kick's async hop exists to keep the admin's
     * PATCH off Slack round trips, not as behaviour under test — running it inline makes the assertions
     * deterministic without a latch.
     */
    private static Executor inlineExecutor() {
        return Runnable::run;
    }

    @Test
    void workspaceWithoutAnActiveSlackConnection_spendsNoBudgetAndTouchesNothing() {
        when(connections.findUse(WS)).thenReturn(NO_MESSAGE_USE);

        var summary = scheduler.syncWorkspaceNow(WS);

        assertThat(summary.requestsUsed()).isZero();
        assertThat(summary.channels()).isZero();
        verify(metadataRefresher, never()).refreshWorkspace(anyLong(), any(), any(BooleanSupplier.class));
        verify(historySyncService, never()).syncWorkspace(anyLong(), any());
    }

    @Test
    void connectedWorkspace_refreshesMetadataThenReconcilesHistory() {
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(historySyncService.syncWorkspace(eq(WS), any(BooleanSupplier.class)))
                .thenReturn(new SlackChannelHistorySyncService.WorkspaceSyncSummary(2, 2, 0, 5L, 3, false, 0));

        var summary = scheduler.syncWorkspaceNow(WS);

        verify(metadataRefresher).refreshWorkspace(eq(WS), eq("T1"), any(BooleanSupplier.class));
        verify(historySyncService).syncWorkspace(eq(WS), any(BooleanSupplier.class));
        assertThat(summary.ingested()).isEqualTo(5L);
    }

    @Test
    void cron_isolatesAFailingWorkspaceFromTheRest() {
        when(monitoredChannelRepository.findDistinctWorkspaceIdsByConsentState("ACTIVE"))
                .thenReturn(List.of(1L, 2L));
        when(connections.findUse(1L)).thenThrow(new IllegalStateException("boom"));
        when(connections.findUse(2L)).thenReturn(NO_MESSAGE_USE);

        scheduler.syncDataCron();

        verify(connections).findUse(2L);
    }

    @Test
    void cron_workspaceWithNoActiveConnection_recordsNoJobAndTouchesNothing() {
        when(monitoredChannelRepository.findDistinctWorkspaceIdsByConsentState("ACTIVE"))
                .thenReturn(List.of(WS));
        when(connections.findUse(WS)).thenReturn(NO_MESSAGE_USE);

        scheduler.syncDataCron();

        verify(syncJobService, never()).run(any(), any());
        verify(historySyncService, never()).syncWorkspace(anyLong(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void cron_connectedWorkspace_recordsAReconciliationJobWhoseBodyRunsTheHistorySync() {
        when(monitoredChannelRepository.findDistinctWorkspaceIdsByConsentState("ACTIVE"))
                .thenReturn(List.of(WS));
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(historySyncService.syncWorkspace(eq(WS), any(BooleanSupplier.class)))
                .thenReturn(new SlackChannelHistorySyncService.WorkspaceSyncSummary(2, 2, 0, 4L, 2, false, 0));

        scheduler.syncDataCron();

        ArgumentCaptor<SyncJobRequest> requestCaptor = ArgumentCaptor.forClass(SyncJobRequest.class);
        ArgumentCaptor<Consumer<SyncJobHandle>> bodyCaptor = ArgumentCaptor.forClass(Consumer.class);
        verify(syncJobService).run(requestCaptor.capture(), bodyCaptor.capture());

        SyncJobRequest request = requestCaptor.getValue();
        assertThat(request.workspaceId()).isEqualTo(WS);
        assertThat(request.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(request.kind()).isEqualTo(IntegrationKind.SLACK);
        assertThat(request.type()).isEqualTo(SyncJobType.RECONCILIATION);
        assertThat(request.trigger()).isEqualTo(SyncJobTrigger.SCHEDULED);

        SyncJobHandle handle = mock(SyncJobHandle.class);
        bodyCaptor.getValue().accept(handle);

        verify(historySyncService).syncWorkspace(eq(WS), any(BooleanSupplier.class));
        verify(handle).progress(eq(2), eq(2), any());
    }

    @Test
    void cron_skipsWorkspaceWhoseConnectionAlreadyHasAnActiveSyncJob_butKeepsSyncingTheRest() {
        // Two workspaces: the conflict must be contained to the first one. With a single workspace this
        // test would pass even if the try/catch were hoisted outside the loop, aborting the whole cron.
        when(monitoredChannelRepository.findDistinctWorkspaceIdsByConsentState("ACTIVE"))
                .thenReturn(List.of(WS, OTHER_WS));
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(connections.findUse(OTHER_WS)).thenReturn(messageUse(binding(OTHER_WS, OTHER_CONNECTION_ID)));

        SyncJob activeJob = mock(SyncJob.class);
        when(activeJob.getConnectionId()).thenReturn(CONNECTION_ID);
        ArgumentCaptor<SyncJobRequest> requestCaptor = ArgumentCaptor.forClass(SyncJobRequest.class);
        doThrow(new SyncJobConflictException(activeJob))
                .when(syncJobService)
                .run(argThat(request -> request != null && request.workspaceId() == WS), any());

        assertThatCode(() -> scheduler.syncDataCron()).doesNotThrowAnyException();

        // The un-conflicted workspace still got its job — the conflict did not abort the fan-out.
        verify(syncJobService, times(2)).run(requestCaptor.capture(), any());
        assertThat(requestCaptor.getAllValues())
                .extracting(SyncJobRequest::workspaceId)
                .containsExactlyInAnyOrder(WS, OTHER_WS);
    }

    @Test
    void shouldReleasePausedReviewsOnlyWhenAChannelResumes() {
        scheduler.onChannelResumed(new SlackChannelConsentService.SlackChannelActivatedEvent(WS, "C1", 51L, false));
        verifyNoInteractions(runs);

        scheduler.onChannelResumed(new SlackChannelConsentService.SlackChannelActivatedEvent(WS, "C1", 51L, true));
        verify(runs).releaseHolds(WS, AgentRunHold.SOURCE_PAUSED);
    }

    /**
     * Consent activation must reach a channel-scoped history sync, not a workspace-wide one: consenting one
     * channel may not spend the workspace's whole request budget replaying every other channel that happens
     * to be behind.
     */
    @Test
    void channelActivation_kicksThatChannelsHistorySync_notTheWholeWorkspace() {
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(historySyncService.syncChannel(eq(WS), eq(51L), any(BooleanSupplier.class)))
                .thenReturn(new SlackChannelHistorySyncService.WorkspaceSyncSummary(1, 1, 0, 12L, 2, false, 0));

        scheduler.onChannelConsentActivated(
                new SlackChannelConsentService.SlackChannelActivatedEvent(WS, "C1", 51L, false));

        var stopped = ArgumentCaptor.forClass(BooleanSupplier.class);
        verify(historySyncService).syncChannel(eq(WS), eq(51L), stopped.capture());
        assertThat(stopped.getValue().getAsBoolean()).isFalse();
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, OTHER_CONNECTION_ID)));
        assertThat(stopped.getValue().getAsBoolean())
                .as("another connection stops the read")
                .isTrue();
        verify(historySyncService, never()).syncWorkspace(anyLong(), any());
        verify(metadataRefresher, never()).refreshWorkspace(anyLong(), any(), any(BooleanSupplier.class));
    }

    /** A disconnected workspace spends no budget on the kick — the same guard the nightly path applies. */
    @Test
    void channelActivation_withoutAnActiveConnection_touchesSlackNotAtAll() {
        when(connections.findUse(WS)).thenReturn(NO_MESSAGE_USE);

        scheduler.onChannelConsentActivated(
                new SlackChannelConsentService.SlackChannelActivatedEvent(WS, "C1", 51L, false));

        verify(historySyncService, never()).syncChannel(anyLong(), anyLong(), any());
    }

    /**
     * The transition already committed when the kick runs, so a failing kick must not escape and must not be
     * retried inline — the nightly pass is the retry net.
     */
    @Test
    void channelActivation_swallowsAFailingKick() {
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(historySyncService.syncChannel(eq(WS), eq(51L), any(BooleanSupplier.class)))
                .thenThrow(new IllegalStateException("slack down"));

        assertThatCode(() -> scheduler.onChannelConsentActivated(
                        new SlackChannelConsentService.SlackChannelActivatedEvent(WS, "C1", 51L, false)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRunASyncThatAnAdminStartsForItsConnection() {
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, CONNECTION_ID)));
        when(historySyncService.syncWorkspace(eq(WS), any(BooleanSupplier.class)))
                .thenReturn(new SlackChannelHistorySyncService.WorkspaceSyncSummary(2, 2, 0, 5L, 3, false, 0));
        var handle = mock(SyncJobHandle.class);

        assertThat(scheduler
                        .syncWorkspaceNow(binding(WS, CONNECTION_ID), handle)
                        .synced())
                .isEqualTo(2);

        verify(handle, never()).reportWarnings();
    }

    @Test
    void shouldNotRunAnAdmittedJobThroughAnotherConnectionToTheSameTeam() {
        when(connections.findUse(WS)).thenReturn(messageUse(binding(WS, OTHER_CONNECTION_ID)));
        var handle = mock(SyncJobHandle.class);
        scheduler.syncWorkspaceNow(binding(WS, CONNECTION_ID), handle);
        verifyNoInteractions(metadataRefresher, historySyncService);
        verify(handle).reportWarnings();
    }

    @Test
    void shouldStopBeforeHistoryWhenTheConnectionChangesDuringMetadataRefresh() {
        var admitted = binding(WS, CONNECTION_ID);
        when(connections.findUse(WS))
                .thenReturn(messageUse(admitted))
                .thenReturn(messageUse(binding(WS, OTHER_CONNECTION_ID)));
        var handle = mock(SyncJobHandle.class);
        scheduler.syncWorkspaceNow(admitted, handle);
        verify(metadataRefresher).refreshWorkspace(eq(WS), eq("T1"), any());
        verifyNoInteractions(historySyncService);
        verify(handle).reportWarnings();
    }

    private static WorkspaceConnectionRef binding(long workspaceId, long id) {
        return new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, "T1", id);
    }
}
