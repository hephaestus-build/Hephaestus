package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelMetadataRefresher;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackChannelHistorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackChannelHistorySyncService.WorkspaceSyncSummary;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackChannelMemberSync;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class SlackSyncTest extends BaseUnitTest {

    private static final long WS = 55L;
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T999", 71L);

    @Mock
    private SlackChannelHistorySyncService history;

    @Mock
    private SlackChannelMetadataRefresher metadata;

    @Mock
    private SlackChannelMemberSync members;

    @Mock
    private MessageTeams teams;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SyncJobHandle handle;

    private SlackSync runner;

    @BeforeEach
    void setUp() {
        runner = new SlackSync(
                history,
                metadata,
                members,
                teams,
                channels,
                new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 5, true, 10));
        lenient().when(teams.findUse(WS)).thenReturn(messageUse(REF));
    }

    private SyncRun<Void, Void> run(SyncRun.Pass pass) {
        var receiver = new Receiver(WS, REF.connectionId());
        var transport = mock(Transport.class);
        when(transport.principal()).thenReturn(new Principal(WS, REF.connectionId(), 1, "slack", "T999", "U1"));
        return new SyncRun<>(
                new ConnectionClient(receiver, transport, Set.of()),
                new ConnectionVersion(1, 1),
                mock(SyncRun.Transactions.class),
                pass,
                handle,
                family -> runner.coverage(receiver, family));
    }

    @Test
    void shouldRefreshMetadataAndReportProgressFromTheSummary() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 2, 1, 7L, 4, false, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(summary);

        runner.sync(run(SyncRun.Pass.FULL));

        verify(metadata).refreshWorkspace(eq(REF), any(), any());
        verify(members).readWorkspace(eq(REF), any());
        verify(handle).progress(eq(3), eq(3), any(SyncProgress.class));
        verify(handle, never()).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheSummaryHasFailedChannels() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(4, 1, 2, 2L, 4, true, 1);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(partial);

        runner.sync(run(SyncRun.Pass.FULL));

        verify(handle).progress(eq(3), eq(4), any(SyncProgress.class));
        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheRequestBudgetIsExhausted() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(3, 1, 2, 2L, 4, true, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(partial);

        runner.sync(run(SyncRun.Pass.FULL));

        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsCancellationObservedByTheSync() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 1, 2, 1L, 1, false, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(summary);
        when(handle.isCancellationRequested()).thenReturn(true);

        runner.sync(run(SyncRun.Pass.FULL));

        verify(handle).reportCancelled();
    }

    @Test
    void shouldNotReadAnotherTeamEvenWithTheSameConnectionId() {
        when(teams.findUse(WS))
                .thenReturn(messageUse(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "TOTHER", REF.connectionId())));
        runner.sync(run(SyncRun.Pass.FULL));
        verifyNoInteractions(metadata, members, history);
        verify(handle).reportWarnings();
    }

    @Test
    void shouldStopBeforeHistoryWhenTheConnectionChangesDuringMetadataRefresh() {
        when(teams.findUse(WS))
                .thenReturn(messageUse(REF))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T999", 72L)));
        runner.sync(run(SyncRun.Pass.FULL));
        verify(metadata).refreshWorkspace(eq(REF), any(), any());
        verifyNoInteractions(history);
        verify(handle).reportWarnings();
    }

    @Test
    void shouldReadMembershipBeforeHistoryWhenOnlyNewChannelsWait() {
        when(history.syncWorkspace(eq(REF), any(), any(), eq(true)))
                .thenReturn(new WorkspaceSyncSummary(1, 1, 0, 0L, 1, false, 0));
        runner.sync(run(SyncRun.Pass.WAITING));
        verifyNoInteractions(metadata);
        var order = inOrder(members, history);
        order.verify(members).readWorkspace(eq(REF), any());
        order.verify(history).syncWorkspace(eq(REF), any(), any(), eq(true));
        verify(handle).progress(eq(1), eq(1), any());
    }

    @Test
    void progressDetail_carriesEveryFieldOfTheSummary() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 1, 2, 7L, 4, true, 2);

        SyncProgress detail = SlackSync.progressDetail(summary);

        assertThat(detail.phase()).isEqualTo(SyncPhase.CHANNELS);
        assertThat(detail.unitsCompleted()).isEqualTo(3);
        assertThat(detail.unitsTotal()).isEqualTo(3);
        assertThat(detail.currentStep())
                .isEqualTo("Synced 1 of 3 channels · 7 messages · 2 skipped · 2 failed · request budget used up");
    }

    @Test
    void progressDetail_usesSingularNounsWhenEachCountIsOne() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(1, 0, 1, 1L, 1, false, 1);

        SyncProgress detail = SlackSync.progressDetail(summary);

        assertThat(detail.currentStep()).isEqualTo("Synced 0 of 1 channel · 1 message · 1 skipped · 1 failed");
    }
}
