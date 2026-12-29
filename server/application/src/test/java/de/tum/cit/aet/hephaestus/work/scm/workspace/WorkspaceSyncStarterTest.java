package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class WorkspaceSyncStarterTest extends BaseUnitTest {
    private static final long WORKSPACE = 5L;
    private static final WorkspaceContext CONTEXT =
            new WorkspaceContext(WORKSPACE, "team", "Team", AccountType.ORG, null, Set.of());

    @Mock
    private ActiveConnections sources;

    @Mock
    private SyncRuns runs;

    private WorkspaceSyncStarter starter;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory(Map.of("runs", runs));
        starter = new WorkspaceSyncStarter(sources, beans.getBeanProvider(SyncRuns.class));
    }

    @Test
    void shouldRequestAnInitialReadForAnAppInstallationWithoutAStoredToken() {
        var app = gitHubApp(1L, 7L);
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(app));
        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITHUB)).thenReturn(SyncJobType.INITIAL);

        starter.start(CONTEXT);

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
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    @Test
    void shouldLogAFailedRequestAndLeaveNoContext(CapturedOutput output) {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitHubApp(1L, 7L)));
        when(runs.continues(IntegrationKind.GITHUB)).thenThrow(new IllegalStateException("fixture"));

        starter.start(CONTEXT);

        assertThat(output).contains("errorType=java.lang.IllegalStateException");
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    @Test
    void shouldStartATokenConnectionOnlyWhileItsTokenIsPresentAndReadable() {
        var connection = gitLab(1L, 3L, "https://gitlab.example.org");
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(connection));
        when(sources.hasToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(false)
                .thenThrow(new CredentialUnreadableException(1L, IntegrationKind.GITLAB, new IllegalStateException()))
                .thenReturn(true);

        starter.start(CONTEXT);
        starter.start(CONTEXT);
        verifyNoInteractions(runs);

        when(runs.continues(IntegrationKind.GITLAB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITLAB)).thenReturn(SyncJobType.RECONCILIATION);
        starter.start(CONTEXT);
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

    /** An administrator can disconnect the source after the start found the workspace connected. */
    @Test
    void shouldStartNothingWithoutASource() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        starter.start(CONTEXT);

        verifyNoInteractions(runs);
    }

    @Test
    void shouldWaitForTheProviderToEndASuspension() {
        when(sources.findActive(WORKSPACE))
                .thenReturn(Optional.of(gitHubApp(1L, 7L, ConnectionProblemType.PROVIDER_SUSPENDED)));
        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);

        starter.start(CONTEXT);

        verify(runs).continues(IntegrationKind.GITHUB);
        verifyNoMoreInteractions(runs);
    }
}
