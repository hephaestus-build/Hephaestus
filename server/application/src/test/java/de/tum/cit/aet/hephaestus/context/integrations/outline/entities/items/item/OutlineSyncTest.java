package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class OutlineSyncTest extends BaseUnitTest {
    private static final Access GRANT = OutlineClientFixture.access(
            7L,
            "team-1",
            "https://wiki.example.test",
            new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 6L));
    private static final Receiver REF = new Receiver(7, 71);

    @Mock
    private Outline access;

    @Mock
    private OutlineDocumentSyncService syncService;

    @Mock
    private OutlineCollectionRepository collections;

    @Mock
    private SyncJobHandle handle;

    private OutlineIntegration reader;

    private SyncRun<Document, Listing> run(SyncRun.Pass pass, String tool, String team, long credential) {
        var client = mock(ConnectionClient.class);
        when(client.receiver()).thenReturn(REF);
        when(client.principal()).thenReturn(new Principal(7, 71, 1, tool, team, "owner"));
        return new SyncRun<>(client, new ConnectionVersion(2, credential), mock(), pass, handle, mock());
    }

    @BeforeEach
    void setUp() {
        when(access.access(REF.workspaceId(), REF.connectionId())).thenReturn(Optional.of(GRANT));
        reader = new OutlineIntegration(access, syncService, mock(), mock(), collections, mock());
    }

    /** The type decides whether a document that Outline did not list is deleted here, so an INITIAL job must keep it. */
    @ParameterizedTest
    @EnumSource(
            value = SyncJobType.class,
            names = {"INITIAL", "RECONCILIATION"})
    void shouldReadTheWholeConnectionWithTheTypeOfTheJob(SyncJobType type) {
        when(handle.firstRead()).thenReturn(type == SyncJobType.INITIAL);
        when(access.accepts(GRANT, Outline.Check.CURRENT)).thenReturn(true);
        reader.sync(run(SyncRun.Pass.FULL, "outline", "team-1", 6));

        verify(syncService).syncWorkspace(eq(GRANT), eq(handle), eq(type), any());
        verify(handle, never()).reportCancelled();
    }

    @Test
    void shouldRefuseAJobForAnotherToolOrTeam() {
        for (var rejected : List.of(
                run(SyncRun.Pass.WAITING, "slack", "team-1", 6),
                run(SyncRun.Pass.WAITING, "outline", "other", 6),
                run(SyncRun.Pass.WAITING, "outline", "team-1", 5))) {
            assertThatThrownBy(() -> reader.sync(rejected)).isInstanceOf(SecurityException.class);
        }
        verify(syncService, never()).syncPendingCollections(any(), any());
    }

    @Test
    void shouldReadOnlyTheCollectionsThatWait() {
        when(access.accepts(GRANT, Outline.Check.CURRENT)).thenReturn(true);
        reader.sync(run(SyncRun.Pass.WAITING, "outline", "team-1", 6));

        verify(syncService).syncPendingCollections(GRANT, handle);
        verify(syncService, never()).syncWorkspace(any(), any(), any(), any());
    }

    @Test
    void shouldReportACancelledJobWhenTheReadStopsEarly() {
        when(handle.isCancellationRequested()).thenReturn(true);

        when(access.accepts(GRANT, Outline.Check.CURRENT)).thenReturn(true);
        reader.sync(run(SyncRun.Pass.FULL, "outline", "team-1", 6));

        verify(handle).reportCancelled();
    }
}
