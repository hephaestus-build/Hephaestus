package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class WorkspaceSyncStarterTest extends BaseUnitTest {
    private static final long WORKSPACE = 5L;
    private static final WorkspaceResumedEvent RESUME = new WorkspaceResumedEvent(WORKSPACE);

    @Mock
    private WorkspaceEventScope scope;

    @Mock
    private ActiveConnections sources;

    @Mock
    private ConnectionStatus connectionStatus;

    @Mock
    private SyncRuns runs;

    private WorkspaceSyncStarter starter;

    @BeforeEach
    void setUp() {
        starter = new WorkspaceSyncStarter(scope, sources, connectionStatus, runs);
        when(scope.admitted(WORKSPACE)).thenReturn(Optional.of(new WorkspaceEventScope.Admitted(WORKSPACE, "team")));
    }

    @Test
    void shouldSkipAWorkspaceThatPausedAgainOrLeftTheScope() {
        when(scope.admitted(WORKSPACE)).thenReturn(Optional.empty());
        starter.onResumed(RESUME);
        verifyNoInteractions(sources, connectionStatus, runs);
    }

    @Test
    void shouldRequestAnInitialReadForAnAppInstallationWithoutAStoredToken() {
        var app = gitHubApp(1L, 7L);
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(app));
        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITHUB)).thenReturn(SyncJobType.INITIAL);

        starter.onResumed(RESUME);

        verify(runs)
                .request(
                        new SyncJobRequest(
                                WORKSPACE,
                                app.connectionId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.INITIAL,
                                SyncJobTrigger.LIFECYCLE,
                                null),
                        null);
    }

    @Test
    void shouldEndTheResumeWhenTheWorkspaceDisappearsOrPausesBeforeAdmission(CapturedOutput output) {
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(gitHubApp(1L, 7L)));
        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITHUB)).thenReturn(SyncJobType.INITIAL);
        when(runs.request(any(), isNull()))
                .thenThrow(new EntityNotFoundException("Workspace", WORKSPACE))
                .thenThrow(new SyncStateConflictException("Paused"));

        starter.onResumed(RESUME);
        starter.onResumed(RESUME);

        verify(runs, times(2)).request(any(), isNull());
        assertThat(output).doesNotContain("Failed to request sync on resume");
    }

    @Test
    void shouldLogAFailedRequest(CapturedOutput output) {
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(gitHubApp(1L, 7L)));
        when(runs.continues(IntegrationKind.GITHUB)).thenThrow(new IllegalStateException("fixture"));

        starter.onResumed(RESUME);

        assertThat(output).contains("errorType=java.lang.IllegalStateException");
    }

    @Test
    void shouldStartATokenConnectionOnlyWhileItsTokenIsPresentAndReadable() {
        var connection = gitLab(1L, 3L, "https://gitlab.example.org");
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(connection));
        when(connectionStatus.hasToken(WORKSPACE, connection.connectionId()))
                .thenReturn(false)
                .thenThrow(new CredentialUnreadableException(1L, IntegrationKind.GITLAB, new IllegalStateException()))
                .thenReturn(true);

        starter.onResumed(RESUME);
        starter.onResumed(RESUME);
        verifyNoInteractions(runs);

        when(runs.continues(IntegrationKind.GITLAB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITLAB)).thenReturn(SyncJobType.RECONCILIATION);
        starter.onResumed(RESUME);
        verify(runs)
                .request(
                        new SyncJobRequest(
                                WORKSPACE,
                                connection.connectionId(),
                                IntegrationKind.GITLAB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.LIFECYCLE,
                                null),
                        null);
    }

    @Test
    void shouldResumeTheOtherHostWhenOneTokenIsMissing() {
        var first = gitLab(1L, 3L, "https://gitlab.example.org");
        var second = gitLab(2L, 3L, "https://another.example.org");
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(first, second));
        when(connectionStatus.hasToken(WORKSPACE, first.connectionId())).thenReturn(false);
        when(connectionStatus.hasToken(WORKSPACE, second.connectionId())).thenReturn(true);
        when(runs.continues(IntegrationKind.GITLAB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITLAB)).thenReturn(SyncJobType.RECONCILIATION);

        starter.onResumed(RESUME);

        verify(runs)
                .request(
                        new SyncJobRequest(
                                WORKSPACE,
                                second.connectionId(),
                                IntegrationKind.GITLAB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.LIFECYCLE,
                                null),
                        null);
        verify(runs, times(1)).request(any(), isNull());
    }

    /** An administrator can disconnect the source after the start found the workspace connected. */
    @Test
    void shouldStartNothingWithoutASource() {
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of());

        starter.onResumed(RESUME);

        verifyNoInteractions(runs);
    }

    @Test
    void shouldWaitForTheProviderToEndASuspension() {
        when(sources.activeSources(WORKSPACE))
                .thenReturn(List.of(gitHubApp(1L, 7L, ConnectionProblemType.PROVIDER_SUSPENDED)));
        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);

        starter.onResumed(RESUME);

        verify(runs).continues(IntegrationKind.GITHUB);
        verifyNoMoreInteractions(runs);
    }
}
