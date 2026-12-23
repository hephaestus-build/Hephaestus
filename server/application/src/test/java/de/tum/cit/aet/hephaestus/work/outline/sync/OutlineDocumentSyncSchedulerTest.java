package de.tum.cit.aet.hephaestus.work.outline.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

class OutlineDocumentSyncSchedulerTest extends BaseUnitTest {

    private static final long WORKSPACE_1 = 7L;
    private static final long WORKSPACE_2 = 8L;
    private static final long CONNECTION_1 = 71L;
    private static final long CONNECTION_2 = 81L;

    @Mock
    private ConnectionQueries queries;

    @Mock
    private OutlineAccess access;

    @Mock
    private OutlineDocumentSyncService syncService;

    @Mock
    private OutlineCollectionRepository collectionRepository;

    @Mock
    private SyncJobService syncJobService;

    private static final WorkspaceConnectionRef FIRST =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE_1, "team-1", CONNECTION_1);
    private static final WorkspaceConnectionRef SECOND =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE_2, "team-2", CONNECTION_2);

    /** Stands in for the handle {@link SyncJobService#run} threads into every job body. */
    @Mock
    private SyncJobHandle jobHandle;

    private OutlineDocumentSyncScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler =
                new OutlineDocumentSyncScheduler(queries, access, syncService, collectionRepository, syncJobService);
    }

    private static Grant grant(WorkspaceConnectionRef ref) {
        return new Grant(
                ref.workspaceId(),
                Objects.requireNonNull(ref.providerAccountId()),
                "https://wiki.example.test",
                new ConnectionFencingToken(ref.connectionId(), IntegrationKind.OUTLINE, 2L, 6L));
    }

    private void active(WorkspaceConnectionRef ref) {
        when(access.findActive(ref.workspaceId())).thenReturn(Optional.of(grant(ref)));
    }

    private void runJobsSynchronously() {
        doAnswer(invocation -> {
                    Consumer<SyncJobHandle> body = invocation.getArgument(1);
                    body.accept(jobHandle);
                    return null;
                })
                .when(syncJobService)
                .run(any(SyncJobRequest.class), any());
    }

    @Test
    void syncAllNow_recordsAReconciliationScheduledJob_perActiveWorkspace_andRunsTheWorkspacePass() {
        when(queries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE_1, WORKSPACE_2));
        active(FIRST);
        active(SECOND);
        runJobsSynchronously();

        int attempted = scheduler.syncAllNow();

        assertThat(attempted).isEqualTo(2);
        ArgumentCaptor<SyncJobRequest> captor = ArgumentCaptor.forClass(SyncJobRequest.class);
        verify(syncJobService, times(2)).run(captor.capture(), any());
        assertThat(captor.getAllValues())
                .extracting(
                        SyncJobRequest::workspaceId,
                        SyncJobRequest::connectionId,
                        SyncJobRequest::type,
                        SyncJobRequest::trigger)
                .containsExactlyInAnyOrder(
                        Tuple.tuple(WORKSPACE_1, CONNECTION_1, SyncJobType.RECONCILIATION, SyncJobTrigger.SCHEDULED),
                        Tuple.tuple(WORKSPACE_2, CONNECTION_2, SyncJobType.RECONCILIATION, SyncJobTrigger.SCHEDULED));
        verify(syncService).syncWorkspace(eq(grant(FIRST)), eq(jobHandle), eq(SyncJobType.RECONCILIATION), any());
        verify(syncService).syncWorkspace(eq(grant(SECOND)), eq(jobHandle), eq(SyncJobType.RECONCILIATION), any());
    }

    @Test
    void syncAllNow_oneWorkspaceHasAnActiveJobAlready_isSkipped_theOtherStillRuns() {
        when(queries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE_1, WORKSPACE_2));
        active(FIRST);
        active(SECOND);

        SyncJob activeJob = mock(SyncJob.class);
        when(activeJob.getConnectionId()).thenReturn(CONNECTION_1);
        when(activeJob.getId()).thenReturn(999L);

        doAnswer(invocation -> {
                    SyncJobRequest request = invocation.getArgument(0);
                    if (request.connectionId() == CONNECTION_1) {
                        throw new SyncJobConflictException(activeJob);
                    }
                    Consumer<SyncJobHandle> body = invocation.getArgument(1);
                    body.accept(jobHandle);
                    return null;
                })
                .when(syncJobService)
                .run(any(SyncJobRequest.class), any());

        assertThatCode(() -> scheduler.syncAllNow()).doesNotThrowAnyException();

        verify(syncService, never())
                .syncWorkspace(eq(grant(FIRST)), eq(jobHandle), eq(SyncJobType.RECONCILIATION), any());
        verify(syncService).syncWorkspace(eq(grant(SECOND)), eq(jobHandle), eq(SyncJobType.RECONCILIATION), any());
    }

    @Test
    void syncAllNow_workspaceLostItsActiveConnectionMeanwhile_isSilentlySkipped() {
        when(queries.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE_1));
        when(access.findActive(WORKSPACE_1)).thenReturn(Optional.empty());

        int attempted = scheduler.syncAllNow();

        assertThat(attempted).isEqualTo(1);
        verify(syncJobService, never()).run(any(), any());
    }

    @Test
    void catchUp_recordsAReconciliationSystemJob_onlyForWorkspacesTheFanOutSaysHavePendingWork() {
        when(collectionRepository.findDistinctWorkspaceIdsWithPendingSync()).thenReturn(List.of(WORKSPACE_1));
        active(FIRST);
        runJobsSynchronously();

        scheduler.catchUp();

        ArgumentCaptor<SyncJobRequest> captor = ArgumentCaptor.forClass(SyncJobRequest.class);
        verify(syncJobService, times(1)).run(captor.capture(), any());
        assertThat(captor.getValue().workspaceId()).isEqualTo(WORKSPACE_1);
        assertThat(captor.getValue().connectionId()).isEqualTo(CONNECTION_1);
        assertThat(captor.getValue().type()).isEqualTo(SyncJobType.RECONCILIATION);
        assertThat(captor.getValue().trigger()).isEqualTo(SyncJobTrigger.SYSTEM);
        verify(syncService).syncPendingCollections(grant(FIRST), jobHandle);
    }

    @Test
    void catchUp_noWorkspaceHasPendingWork_recordsNoJobAndRunsNothing() {
        when(collectionRepository.findDistinctWorkspaceIdsWithPendingSync()).thenReturn(List.of());

        scheduler.catchUp();

        verify(syncJobService, never()).run(any(), any());
        verify(syncService, never()).syncPendingCollections(any(), any());
    }

    @Test
    void catchUp_jobAlreadyActive_isSkippedWithoutPropagating() {
        when(collectionRepository.findDistinctWorkspaceIdsWithPendingSync()).thenReturn(List.of(WORKSPACE_1));
        active(FIRST);
        SyncJob activeJob = mock(SyncJob.class);
        when(activeJob.getConnectionId()).thenReturn(CONNECTION_1);
        when(activeJob.getId()).thenReturn(1000L);
        doThrow(new SyncJobConflictException(activeJob)).when(syncJobService).run(any(), any());

        assertThatCode(() -> scheduler.catchUp()).doesNotThrowAnyException();
        verify(syncService, never()).syncPendingCollections(any(), any());
    }
}
