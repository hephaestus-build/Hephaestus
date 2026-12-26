package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceClosingAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class InstallationAccessTest extends BaseUnitTest {
    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ApplicationEventPublisher events;

    private InstallationAccess listener;
    private final Connection installation =
            new Connection(WORKSPACE, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));

    @BeforeEach
    void setUp() {
        listener = new InstallationAccess(
                new WorkspaceRootsAdapter(workspaceRepository, mock(), mock()),
                new WorkspaceClosingAdapter(workspaceRepository),
                connections,
                events,
                Clock.systemUTC());
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovedItsInstallation() {
        Workspace workspace = locked();
        installation.end();
        listener.onRemovedAtProvider(
                new ConnectionLifecycleEvent.RemovedAtProvider(CONNECTION, WORKSPACE, IntegrationKind.GITHUB));
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void shouldKeepAnAdminsPauseWhenTheConnectionEnds() {
        Workspace workspace = locked();
        workspace.suspend();
        workspace.suspendByProvider();
        installation.end();
        listener.onDeactivated(
                new ConnectionLifecycleEvent.Deactivated(CONNECTION, WORKSPACE, IntegrationKind.GITHUB, 2, true));
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getSuspendedByProviderAt()).isNull();
    }

    /** Such a connection has a token of its own, so its end does not remove the access of the workspace. */
    @Test
    void shouldLeaveTheWorkspaceUnchangedWhenTheConnectionIsNoInstallation() {
        var token = new Connection(WORKSPACE, IntegrationKind.GITHUB, new GitHubPatConfig(null));
        when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE)).thenReturn(Optional.of(token));
        ConnectionFixtures.reachState(token, ConnectionState.ACTIVE);
        reported(true);
        listener.onRemovedAtProvider(
                new ConnectionLifecycleEvent.RemovedAtProvider(CONNECTION, WORKSPACE, IntegrationKind.GITHUB));
        token.end();
        listener.onDeactivated(new ConnectionLifecycleEvent.Deactivated(
                CONNECTION, WORKSPACE, IntegrationKind.GITHUB, token.getLifecycleGeneration(), true));
        verifyNoInteractions(workspaceRepository, events);
    }

    @Test
    void shouldRequestOneFirstReadWhenGitHubEndsTheSuspension() {
        Workspace workspace = locked();
        reported(true);
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
        reported(false);
        reported(false);
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        verify(events).publishEvent(any(ConnectionAccessRestoredEvent.class));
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
        verifyNoInteractions(events);
    }

    /** A webhook and the server start report an installation that GitHub never suspended too. */
    @Test
    void shouldNotSyncWhenTheReportEndsNoPause() {
        locked();

        reported(false);

        verifyNoInteractions(events);
    }

    private Workspace locked() {
        ReflectionTestUtils.setField(installation, "id", CONNECTION);
        ConnectionFixtures.reachState(installation, ConnectionState.ACTIVE);
        when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE)).thenReturn(Optional.of(installation));
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE);
        when(workspaceRepository.findByIdForUpdate(WORKSPACE)).thenReturn(Optional.of(workspace));
        return workspace;
    }

    private void reported(boolean suspended) {
        listener.onSuspensionReported(new ConnectionLifecycleEvent.SuspensionReported(
                CONNECTION, WORKSPACE, IntegrationKind.GITHUB, suspended));
    }
}
