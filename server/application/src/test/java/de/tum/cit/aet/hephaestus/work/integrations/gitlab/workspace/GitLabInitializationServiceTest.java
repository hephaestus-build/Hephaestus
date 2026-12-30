package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
import org.springframework.test.util.ReflectionTestUtils;

@Tag("unit")
class GitLabInitializationServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private WorkspaceLookup workspaceLookup;

    @Mock
    private WorkspaceProviderAccounts providerAccounts;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private WorkspaceRepositoryMonitors monitors;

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

    private static final long CONNECTED_PROVIDER_ID = 100L;

    private final RepositorySources repositorySources = mock(RepositorySources.class);

    @Mock
    private GitLabRepositoryMonitors repositoryMonitors;

    // The sync services a test sets; every other one is null. Group project discovery is set by default.
    private @Nullable GitLabGroupSyncService groupSyncService;

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        lenient()
                .when(repositorySources.providerId(anyLong(), eq(IntegrationKind.GITLAB.path())))
                .thenReturn(Optional.of(CONNECTED_PROVIDER_ID));

        lenient().when(locks.hold(eq(1L), any())).thenReturn(Optional.of(mock()));
        lenient().when(scopeSyncProvider.getObject()).thenReturn(scopeSync);

        groupSyncService = gitLabGroupSyncService;

        workspace = new Workspace();
        workspace.setAccountLogin("my-group/subgroup");
        ReflectionTestUtils.setField(workspace, "id", 1L);

        lenient()
                .when(sources.findActive(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenAnswer(invocation -> Optional.of(withAccountPath(
                        gitLab(11L, 42L, "https://gitlab.com"), Objects.requireNonNull(workspace.getAccountLogin()))));
        lenient().when(connectionStatus.hasToken(anyLong(), eq(11L))).thenReturn(true);
    }

    private GitLabInitializationService initService() {
        return new GitLabInitializationService(
                workspaceLookup,
                groupSyncService,
                scopeSyncProvider,
                sources,
                connectionStatus,
                new GitLabOrganizationLinkService(
                        workspaces,
                        workspaceLookup,
                        providerAccounts,
                        organizationRepository,
                        mock(),
                        repositorySources,
                        monitors,
                        sources,
                        locks,
                        mock(),
                        mock()),
                repositoryMonitors);
    }

    private Repository createRepo(String nameWithOwner) {
        Repository repo = new Repository();
        repo.setId(nameWithOwner.endsWith("project-a") ? 10L : 20L);
        repo.setNameWithOwner(nameWithOwner);
        GitLabAdmissionTestFixtures.permit(projectAdmission, 1L, repo, repo.getId());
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
            workspace.setAccountLogin("");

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
            List<Repository> repos = List.of(createRepo("my-group/project-a"), createRepo("my-group/project-b"));
            GitLabSyncResult syncResult = GitLabSyncResult.completed(repos, 1, 0, 0);

            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(syncResult);

            Organization organization = new Organization();
            ReflectionTestUtils.setField(organization, "id", 10L);
            organization.setLogin("my-group/subgroup");
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.of(organization));
            when(workspaceLookup.find(1L)).thenReturn(Optional.of(workspace));
            when(workspaces.linkOrganization(1L, 11L, 10L)).thenReturn(true);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(2));

            verify(workspaces).linkOrganization(workspace.getId(), 11L, organization.getId());

            verify(repositoryMonitors).monitorAll(workspace, 11L, repos);
        }

        @ParameterizedTest
        @EnumSource(
                value = GitLabSyncResult.Status.class,
                names = {"COMPLETED_WITH_ERRORS", "ABORTED_RATE_LIMIT", "ABORTED_ERROR"})
        void shouldMonitorFoundRepositoriesWhenDiscoveryIsIncomplete(GitLabSyncResult.Status status) {
            Repository found = createRepo("my-group/project-a");
            stubDiscovery(new GitLabSyncResult(status, List.of(found), 1, 1, 0, 0));

            SyncResult expected = switch (status) {
                case COMPLETED_WITH_ERRORS -> SyncResult.completedWithWarnings(1);
                case ABORTED_RATE_LIMIT -> SyncResult.abortedRateLimit(1);
                case ABORTED_ERROR -> SyncResult.abortedError(1);
                case COMPLETED -> SyncResult.completed(1);
            };
            assertThat(initService().initialize(workspace)).isEqualTo(expected);

            verify(repositoryMonitors).monitorAll(workspace, 11L, List.of(found));
        }

        @Test
        void shouldNotCreateMonitorsWhenSyncReturnsEmpty() {
            GitLabSyncResult emptyResult = GitLabSyncResult.completed(Collections.emptyList(), 1, 0, 0);

            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(emptyResult);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(0));

            verify(repositoryMonitors, never()).monitorAll(any(), anyLong(), any());
            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
        }

        @Test
        void shouldSkipDiscoveryWhenSyncServiceUnavailable() {
            groupSyncService = null;

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(any(), anyLong(), any());
        }

        @Test
        void shouldCompleteInitializationWhenProjectDiscoveryFails() {
            when(gitLabGroupSyncService.syncGroupProjects(anyLong(), any(), any()))
                    .thenThrow(new RuntimeException("GraphQL timeout"));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(any(), anyLong(), any());
        }

        @Test
        void shouldPropagateMonitorFailureRatherThanDowngradeItToWarnings() {
            List<Repository> repos = List.of(createRepo("my-group/project-a"));
            stubDiscovery(GitLabSyncResult.completed(repos, 1, 0, 0));
            when(repositoryMonitors.monitorAll(workspace, 11L, repos))
                    .thenThrow(new IllegalStateException("Monitor persistence failed"));

            assertThatThrownBy(() -> initService().initialize(workspace))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Monitor persistence failed");
        }

        @Test
        void shouldSkipOrgLinkingWhenAlreadyLinked() {
            Organization existingOrg = new Organization();
            existingOrg.setId(5L);
            existingOrg.setLogin("my-group/subgroup");
            when(providerAccounts.organizationId(workspace.getId(), 11L)).thenReturn(Optional.of(existingOrg.getId()));

            List<Repository> repos = List.of(createRepo("my-group/project-a"));
            GitLabSyncResult syncResult = GitLabSyncResult.completed(repos, 1, 0, 0);
            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(syncResult);

            initService().initialize(workspace);

            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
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

    @Nested
    class LinkWorkspaceToOrganization {

        @Test
        void shouldSkipWhenAlreadyLinked() {
            Organization existingOrg = new Organization();
            existingOrg.setId(5L);
            when(providerAccounts.organizationId(workspace.getId(), 11L)).thenReturn(Optional.of(existingOrg.getId()));

            initService().linkWorkspaceToOrganization(workspace);

            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
        }

        @Test
        void shouldSkipWhenBlankLogin() {
            workspace.setAccountLogin("");

            initService().linkWorkspaceToOrganization(workspace);

            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
        }

        @Test
        void shouldLinkOrganization() {
            Organization organization = new Organization();
            ReflectionTestUtils.setField(organization, "id", 10L);

            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.of(organization));
            when(workspaceLookup.find(1L)).thenReturn(Optional.of(workspace));
            when(workspaces.linkOrganization(1L, 11L, 10L)).thenReturn(true);

            initService().linkWorkspaceToOrganization(workspace);

            // In-memory reference must be updated too, for subsequent init phases in the same call.
            verify(workspaces).linkOrganization(workspace.getId(), 11L, organization.getId());
        }

        @Test
        void shouldNotLinkWhenNotFound() {
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.empty());

            initService().linkWorkspaceToOrganization(workspace);

            verify(workspaces, never()).linkOrganization(anyLong(), anyLong(), anyLong());
        }

        @Test
        void shouldNotLinkWhenWorkspaceDeleted() {
            Organization organization = new Organization();
            ReflectionTestUtils.setField(organization, "id", 10L);
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.of(organization));
            when(workspaceLookup.find(1L)).thenReturn(Optional.empty());

            initService().linkWorkspaceToOrganization(workspace);

            verify(workspaces, never()).linkOrganization(anyLong(), anyLong(), anyLong());
        }
    }
}
