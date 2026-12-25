package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class GitHubConnectionStateListenerTest extends BaseUnitTest {

    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private ActiveConnections sources;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private GitHubDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    private GitHubConnectionStateListener listener;

    @BeforeEach
    void setUp() {
        listener = new GitHubConnectionStateListener(
                sources,
                workspaces,
                new WorkspaceRootsAdapter(workspaceRepository, mock(), mock()),
                dataSyncTrigger,
                monitoringExecutor);
        lenient()
                .doAnswer(invocation -> {
                    invocation.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(monitoringExecutor)
                .execute(any(Runnable.class));
    }

    @ParameterizedTest
    @EnumSource(
            value = AuthMode.class,
            names = {"ACCESS_TOKEN", "INSTALLATION_APP"})
    void shouldSyncOnceWhenAConnectionActivates(AuthMode mode) {
        workspace("ACTIVE", true);
        activeConnection(CONNECTION, mode);

        activated(IntegrationKind.GITHUB);

        verify(dataSyncTrigger).syncNewConnection(WORKSPACE);
        verifyNoMoreInteractions(dataSyncTrigger);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "PURGED"})
    void shouldNotSyncWhenTheWorkspaceIsNotActiveAnyMore(String status) {
        workspace(status, false);

        activated(IntegrationKind.GITHUB);

        verifyNoInteractions(dataSyncTrigger);
    }

    @Test
    void shouldNotSyncWhenTheConnectionEndedAfterItsActivation() {
        workspace("ACTIVE", true);
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        activated(IntegrationKind.GITHUB);

        verifyNoInteractions(dataSyncTrigger);
    }

    /** The connection that took its place has its own activation. */
    @Test
    void shouldNotSyncWhenAnotherConnectionIsActive() {
        workspace("ACTIVE", true);
        activeConnection(CONNECTION + 1, AuthMode.INSTALLATION_APP);

        activated(IntegrationKind.GITHUB);

        verifyNoInteractions(dataSyncTrigger);
    }

    @Test
    void shouldIgnoreTheConnectionOfAnotherProvider() {
        activated(IntegrationKind.GITLAB);
        listener.onSuspensionReported(
                new ConnectionLifecycleEvent.SuspensionReported(CONNECTION, WORKSPACE, IntegrationKind.GITLAB, true));

        verifyNoInteractions(sources, workspaces, workspaceRepository, dataSyncTrigger, monitoringExecutor);
    }

    @Test
    void shouldPauseTheWorkspaceUntilGitHubEndsTheSuspensionAndThenSyncOnceAfterTheCommit() {
        Workspace workspace = locked();
        reported(true);
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
        workspace("ACTIVE", true);
        activeConnection(CONNECTION, AuthMode.INSTALLATION_APP);

        TransactionSynchronizationManager.initSynchronization();
        try {
            reported(false);
            assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
            verifyNoInteractions(dataSyncTrigger, monitoringExecutor);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        verify(dataSyncTrigger).syncNewConnection(WORKSPACE);
        verifyNoMoreInteractions(dataSyncTrigger);
    }

    @Test
    void shouldPauseOnceWhenGitHubReportsTheSameSuspensionTwice() {
        Workspace workspace = locked();
        reported(true);
        var paused = workspace.getSuspendedByProviderAt();

        reported(true);

        assertThat(workspace.getSuspendedByProviderAt()).isNotNull().isEqualTo(paused);
        verify(workspaceRepository, times(1)).save(workspace);
    }

    @Test
    void shouldKeepAnAdminsPauseAndNotSyncWhenGitHubEndsTheSuspension() {
        Workspace workspace = locked();
        workspace.suspend();
        workspace.suspendByProvider();

        reported(false);

        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getSuspendedByProviderAt()).isNull();
        verifyNoInteractions(dataSyncTrigger, monitoringExecutor);
    }

    /** A webhook and the server start report an installation that GitHub never suspended too. */
    @Test
    void shouldNotSyncWhenTheReportEndsNoPause() {
        locked();

        reported(false);

        verifyNoInteractions(dataSyncTrigger, monitoringExecutor);
    }

    private Workspace locked() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE);
        when(workspaceRepository.findByIdForUpdate(WORKSPACE)).thenReturn(Optional.of(workspace));
        return workspace;
    }

    private void reported(boolean suspended) {
        listener.onSuspensionReported(new ConnectionLifecycleEvent.SuspensionReported(
                CONNECTION, WORKSPACE, IntegrationKind.GITHUB, suspended));
    }

    private void activated(IntegrationKind kind) {
        listener.onActivated(new ConnectionLifecycleEvent.Activated(CONNECTION, WORKSPACE, kind));
    }

    private void workspace(String status, boolean active) {
        when(workspaces.findState(WORKSPACE))
                .thenReturn(Optional.of(new WorkspaceState(WORKSPACE, "acme", status, active)));
    }

    private void activeConnection(long connection, AuthMode mode) {
        when(sources.findActive(WORKSPACE))
                .thenReturn(Optional.of(
                        mode == AuthMode.INSTALLATION_APP
                                ? gitHubApp(connection, 100L)
                                : gitHubToken(connection, "https://github.com")));
    }
}
