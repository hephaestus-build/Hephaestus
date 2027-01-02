package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

@Tag("unit")
class GitLabInitializationServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceLookup workspaceLookup;

    @Mock
    private GitLabOrganizationLinkService organizationLinks;

    @Mock
    private ObjectProvider<GitLabScopeSync> scopeSyncProvider;

    @Mock
    private GitLabScopeSync scopeSync;

    @Mock
    private SyncExecutionHandle handle;

    @Mock
    private GitLabGroupSyncService gitLabGroupSyncService;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private ActiveConnections sources;

    @Mock
    private ConnectionStatus connectionStatus;

    @Mock
    private GitLabRepositoryMonitors repositoryMonitors;

    // The sync services a test sets; every other one is null. Group project discovery is set by default.
    private @Nullable GitLabGroupSyncService groupSyncService;

    private final WorkspaceContext workspace =
            new WorkspaceContext(1L, "my-workspace", "My Workspace", null, null, Set.of());
    private String accountPath = "my-group/subgroup";

    @BeforeEach
    void setUp() {
        lenient().when(scopeSyncProvider.getObject()).thenReturn(scopeSync);

        groupSyncService = gitLabGroupSyncService;

        lenient()
                .when(sources.findActive(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenAnswer(invocation ->
                        Optional.of(withAccountPath(gitLab(11L, 42L, "https://gitlab.com"), accountPath)));
        lenient().when(connectionStatus.hasToken(anyLong(), eq(11L))).thenReturn(true);
    }

    private GitLabInitializationService initService() {
        return new GitLabInitializationService(
                workspaceLookup,
                groupSyncService,
                scopeSyncProvider,
                sources,
                connectionStatus,
                organizationLinks,
                repositoryMonitors);
    }

    private static Project project(String path) {
        Project repo = new Project();
        repo.setId(path.endsWith("project-a") ? 10L : 20L);
        repo.setPathWithNamespace(path);
        return repo;
    }

    @Nested
    class InitializeGuards {

        @Test
        void shouldSkipWhenTheWorkspaceHasNoGitLabConnection() {
            when(sources.findActive(anyLong(), eq(IntegrationKind.GITLAB))).thenReturn(Optional.empty());

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(0));

            verifyNoInteractions(gitLabGroupSyncService);
        }

        @Test
        void shouldSkipWhenTheConnectionHasNoToken() {
            when(connectionStatus.hasToken(anyLong(), eq(11L))).thenReturn(false);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verifyNoInteractions(gitLabGroupSyncService);
        }

        @Test
        void shouldSkipEmptyAccountLogin() {
            accountPath = "";

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verifyNoInteractions(gitLabGroupSyncService);
        }
    }

    /** Stubs the group project discovery to return {@code result}. */
    private void stubDiscovery(GitLabSyncResult result) {
        when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                .thenReturn(result);
    }

    @Nested
    class InitializeDiscovery {

        @Test
        void shouldNotDiscoverProjectsWhileTheCredentialIsRefused() {
            when(sources.findActive(1L, IntegrationKind.GITLAB))
                    .thenReturn(Optional.of(withAccountPath(
                            gitLab(11L, 42L, "https://gitlab.com", ConnectionProblemType.CREDENTIAL_REFUSED),
                            "my-group/subgroup")));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verifyNoInteractions(gitLabGroupSyncService);
        }

        @Test
        void shouldDiscoverAndCreateMonitors() throws Exception {
            List<Project> repos = List.of(project("my-group/project-a"), project("my-group/project-b"));
            GitLabSyncResult syncResult = GitLabSyncResult.completed(repos, 1, 0, 0);

            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(syncResult);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(2));

            verify(organizationLinks).link(1L);

            verify(repositoryMonitors).monitorAll(1L, 11L, repos);
        }

        @ParameterizedTest
        @EnumSource(
                value = GitLabSyncResult.Status.class,
                names = {"COMPLETED_WITH_ERRORS", "ABORTED_RATE_LIMIT", "ABORTED_ERROR"})
        void shouldMonitorFoundRepositoriesWhenDiscoveryIsIncomplete(GitLabSyncResult.Status status) {
            Project found = project("my-group/project-a");
            stubDiscovery(new GitLabSyncResult(status, List.of(found), 1, 1, 0, 0));

            SyncResult expected = switch (status) {
                case COMPLETED_WITH_ERRORS -> SyncResult.completedWithWarnings(1);
                case ABORTED_RATE_LIMIT -> SyncResult.abortedRateLimit(1);
                case ABORTED_ERROR -> SyncResult.abortedError(1);
                case COMPLETED -> SyncResult.completed(1);
            };
            assertThat(initService().initialize(workspace)).isEqualTo(expected);

            verify(repositoryMonitors).monitorAll(1L, 11L, List.of(found));
        }

        @Test
        void shouldNotCreateMonitorsWhenSyncReturnsEmpty() {
            GitLabSyncResult emptyResult = GitLabSyncResult.completed(Collections.emptyList(), 1, 0, 0);

            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(emptyResult);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(0));

            verify(repositoryMonitors, never()).monitorAll(anyLong(), anyLong(), any());
            verifyNoInteractions(organizationLinks);
        }

        @Test
        void shouldSkipDiscoveryWhenSyncServiceUnavailable() {
            groupSyncService = null;

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(anyLong(), anyLong(), any());
        }

        @Test
        void shouldCompleteInitializationWhenProjectDiscoveryFails() {
            when(gitLabGroupSyncService.syncGroupProjects(anyLong(), any(), any()))
                    .thenThrow(new RuntimeException("GraphQL timeout"));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(anyLong(), anyLong(), any());
        }

        @Test
        void shouldPropagateMonitorFailureRatherThanDowngradeItToWarnings() {
            List<Project> repos = List.of(project("my-group/project-a"));
            stubDiscovery(GitLabSyncResult.completed(repos, 1, 0, 0));
            when(repositoryMonitors.monitorAll(1L, 11L, repos))
                    .thenThrow(new IllegalStateException("Monitor persistence failed"));

            assertThatThrownBy(() -> initService().initialize(workspace))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Monitor persistence failed");
        }
    }

    @Nested
    class FirstRead {
        @Test
        void shouldRunSync() {
            when(gitLabGroupSyncService.syncGroupProjects(anyLong(), any(), any()))
                    .thenReturn(GitLabSyncResult.completed(List.of(), 1, 0, 0));
            when(scopeSync.afterDiscovery(1L, handle)).thenReturn(true);
            when(workspaceLookup.find(1L)).thenReturn(Optional.of(workspace));

            initService().syncNewConnection(1L, handle);

            verify(scopeSync).afterDiscovery(1L, handle);
        }

        @Test
        void shouldSkipWhenNotFound() {
            when(workspaceLookup.find(99L)).thenReturn(Optional.empty());

            initService().syncNewConnection(99L, handle);

            verifyNoInteractions(scopeSync);
        }
    }
}
