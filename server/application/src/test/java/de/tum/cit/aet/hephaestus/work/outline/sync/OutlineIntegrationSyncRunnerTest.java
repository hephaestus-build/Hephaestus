package de.tum.cit.aet.hephaestus.work.outline.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class OutlineIntegrationSyncRunnerTest extends BaseUnitTest {
    private static final DocumentGrant GRANT = new DocumentGrant(
            7L,
            "team-1",
            "https://wiki.example.test",
            new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 6L));
    private static final WorkspaceConnectionRef REF = GRANT.ref();

    @Mock
    private DocumentRequests access;

    @Mock
    private OutlineDocumentSyncService syncService;

    @Mock
    private OutlineCollectionRepository collections;

    @Mock
    private SyncJobHandle handle;

    private OutlineIntegrationSyncRunner runner;

    @BeforeEach
    void setUp() {
        when(access.find(REF)).thenReturn(Optional.of(GRANT));
        runner = new OutlineIntegrationSyncRunner(access, syncService, collections, "0 0 3 * * *");
    }

    /** The type decides whether a document that Outline did not list is deleted here, so an INITIAL job must keep it. */
    @ParameterizedTest
    @EnumSource(
            value = SyncJobType.class,
            names = {"INITIAL", "RECONCILIATION"})
    void shouldReadTheWholeConnectionWithTheTypeOfTheJob(SyncJobType type) {
        runner.reconcile(REF, handle, type);

        verify(syncService).syncWorkspace(eq(GRANT), eq(handle), eq(type), any());
        verify(handle, never()).reportCancelled();
    }

    @Test
    void shouldReadOnlyTheCollectionsThatWait() {
        runner.readWaiting(REF, handle);

        verify(syncService).syncPendingCollections(GRANT, handle);
        verify(syncService, never()).syncWorkspace(any(), any(), any(), any());
    }

    @Test
    void shouldReportACancelledJobWhenTheReadStopsEarly() {
        when(handle.isCancellationRequested()).thenReturn(true);

        runner.reconcile(REF, handle, SyncJobType.RECONCILIATION);

        verify(handle).reportCancelled();
    }

    @Test
    void shouldNameItsScheduleSoThatItsJobsContinue() {
        assertThat(runner.schedule()).contains("0 0 3 * * *");
    }
}
