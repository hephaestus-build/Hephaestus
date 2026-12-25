package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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

class GitHubConnectionStateListenerTest extends BaseUnitTest {

    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private ActiveConnections sources;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private GitHubDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    private GitHubConnectionStateListener listener;

    @BeforeEach
    void setUp() {
        listener = new GitHubConnectionStateListener(sources, workspaces, dataSyncTrigger, monitoringExecutor);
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
        listener.onSuspensionChanged(
                new ConnectionLifecycleEvent.SuspensionChanged(CONNECTION, WORKSPACE, IntegrationKind.GITLAB, false));

        verifyNoInteractions(sources, workspaces, dataSyncTrigger, monitoringExecutor);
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
