package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    /** Each start as the tool, whether it is a full sync, and the installation that the log lines name. */
    private final List<String> started = new ArrayList<>();

    @Mock
    private ActiveConnections sources;

    private WorkspaceSyncStarter starter;

    @BeforeEach
    void setUp() {
        starter = new WorkspaceSyncStarter(
                sources, List.of(trigger(IntegrationKind.GITHUB), trigger(IntegrationKind.GITLAB)), mock());
    }

    private WorkspaceDataSyncTrigger trigger(IntegrationKind kind) {
        return new WorkspaceDataSyncTrigger() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public void syncOnStartup(long workspaceId, boolean fullSync) {
                var context = Objects.requireNonNull(WorkspaceContextHolder.getContext());
                started.add(kind + " " + workspaceId + " " + fullSync + " " + context.installationId());
            }

            @Override
            public void syncAllRepositories(long workspaceId) {
                throw new AssertionError("The tool decides what a start syncs");
            }

            @Override
            public void syncSingleSyncTarget(long syncTargetId) {
                throw new AssertionError("A start names no repository");
            }
        };
    }

    @Test
    void shouldLeaveAStoredJobToItsServerAndAskForAnInitialGitHubReadOnResume() {
        var runs = mock(SyncRuns.class);
        var beans = new StaticListableBeanFactory(Map.of("runs", runs));
        var stored = new WorkspaceSyncStarter(sources, List.of(), beans.getBeanProvider(SyncRuns.class));
        var app = gitHubApp(1L, 7L);
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(app));
        assertThat(stored.hasSource(WORKSPACE)).isFalse();
        verifyNoInteractions(runs);

        when(runs.continues(IntegrationKind.GITHUB)).thenReturn(true);
        when(runs.resumeType(IntegrationKind.GITHUB)).thenReturn(SyncJobType.INITIAL);
        stored.start(CONTEXT, true);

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

    /** An app installation has no stored token to read. A second context would warn about a leak that is none. */
    @Test
    void shouldStartAnAppInstallationWithoutAStoredToken(CapturedOutput output) {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitHubApp(1L, 7L)));

        starter.start(CONTEXT, false);

        assertThat(started).containsExactly("GITHUB 5 false 7");
        assertThat(WorkspaceContextHolder.getContext()).isNull();
        assertThat(output).contains("Completed monitoring").doesNotContain("Detected context overwrite");
    }

    @Test
    void shouldLogAFailedStartAndLeaveNoContext(CapturedOutput output) {
        when(sources.findActive(WORKSPACE))
                .thenThrow(new IllegalStateException("two active source connections"))
                .thenReturn(Optional.of(gitHubApp(1L, 7L)));
        var failing = new WorkspaceSyncStarter(sources, List.of(failingTrigger()), mock());

        failing.start(CONTEXT, true);
        failing.start(CONTEXT, true);

        assertThat(output)
                .contains(
                        "errorType=java.lang.IllegalStateException",
                        "errorType=java.lang.UnsupportedOperationException");
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    private WorkspaceDataSyncTrigger failingTrigger() {
        return new WorkspaceDataSyncTrigger() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.GITHUB;
            }

            @Override
            public void syncOnStartup(long workspaceId, boolean fullSync) {
                throw new UnsupportedOperationException("The sync failed");
            }

            @Override
            public void syncAllRepositories(long workspaceId) {}

            @Override
            public void syncSingleSyncTarget(long syncTargetId) {}
        };
    }

    @Test
    void shouldStartATokenConnectionOnlyWhileItsTokenIsPresentAndReadable() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitLab(1L, 3L, "https://gitlab.example.org")));
        when(sources.hasToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(false)
                .thenThrow(new CredentialUnreadableException(1L, IntegrationKind.GITLAB, new IllegalStateException()))
                .thenReturn(true);

        starter.start(CONTEXT, true);
        assertThat(started).as("missing").isEmpty();
        starter.start(CONTEXT, true);
        assertThat(started).as("unreadable").isEmpty();
        starter.start(CONTEXT, true);
        assertThat(started).containsExactly("GITLAB 5 true null");
    }

    /** An administrator can disconnect the source after the start found the workspace connected. */
    @Test
    void shouldStartNothingWithoutASource() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        starter.start(CONTEXT, true);

        assertThat(started).isEmpty();
        assertThat(starter.hasSource(WORKSPACE)).isFalse();
    }

    /** The end of a suspension starts a sync of its own. A refused credential does not end by itself. */
    @Test
    void shouldLeaveOutOnlyASourceThatItsProviderSuspends() {
        when(sources.findActive(WORKSPACE))
                .thenReturn(Optional.of(gitHubApp(1L, 7L, ConnectionProblemType.PROVIDER_SUSPENDED)))
                .thenReturn(Optional.of(gitHubApp(1L, 7L, ConnectionProblemType.CREDENTIAL_REFUSED)))
                .thenReturn(Optional.of(gitHubApp(1L, 7L)));

        assertThat(starter.hasSource(WORKSPACE)).as("suspended").isFalse();
        assertThat(starter.hasSource(WORKSPACE)).as("refused").isTrue();
        assertThat(starter.hasSource(WORKSPACE)).isTrue();
    }
}
