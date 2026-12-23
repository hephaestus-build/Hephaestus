package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabSyncSetup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Collections;
import java.util.List;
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
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

@Tag("unit")
class GitLabInitializationServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private WorkspaceLookup workspaceLookup;

    @Mock
    private WorkspaceProviderAccounts providerAccounts;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private WorkspaceRepositoryMonitors monitors;

    @Mock
    private ObjectProvider<GitLabSyncSetup> setupProvider;

    @Mock
    private ObjectProvider<GitLabDataSyncTrigger> dataSyncTriggerProvider;

    @Mock
    private GitLabDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    @Mock
    private GitLabGroupSyncService gitLabGroupSyncService;

    @Mock
    private GitLabSyncSetup setup;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private SourceConnections sources;

    @Mock
    private SourceCredentials credentials;

    private static final long CONNECTED_PROVIDER_ID = 100L;

    private final WorkspaceActorSelector actorSelector = mock(WorkspaceActorSelector.class);

    @Mock
    private GitLabRepositoryMonitors repositoryMonitors;

    // The sync services a test sets; every other one is null. Group project discovery is set by default.
    private @Nullable GitLabGroupSyncService groupSyncService;

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        lenient().when(actorSelector.connectedProviderId(anyLong())).thenReturn(Optional.of(CONNECTED_PROVIDER_ID));

        lenient().when(dataSyncTriggerProvider.getObject()).thenReturn(dataSyncTrigger);

        groupSyncService = gitLabGroupSyncService;

        workspace = new Workspace();
        workspace.setAccountLogin("my-group/subgroup");
        ReflectionTestUtils.setField(workspace, "id", 1L);

        lenient().when(sources.findActive(anyLong())).thenReturn(Optional.of(gitLab(11L, 42L, "https://gitlab.com")));
        lenient()
                .when(credentials.findActiveBearerToken(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenReturn(Optional.of(new BearerToken("glpat-test-token", null)));
    }

    private GitLabInitializationService initService() {
        return new GitLabInitializationService(
                workspaceLookup,
                groupSyncService,
                setupProvider,
                dataSyncTriggerProvider,
                sources,
                credentials,
                new GitLabOrganizationLinkService(
                        workspaces,
                        workspaceLookup,
                        providerAccounts,
                        organizationRepository,
                        mock(),
                        actorSelector,
                        monitors,
                        sources,
                        mock()),
                repositoryMonitors,
                monitoringExecutor);
    }

    /** Configures the executor mock to run submitted tasks synchronously. */
    private void executeSubmittedTasksSynchronously() {
        doAnswer(invocation -> {
                    Runnable task = invocation.getArgument(0);
                    task.run();
                    return null;
                })
                .when(monitoringExecutor)
                .execute(any(Runnable.class));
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
            when(sources.findActive(anyLong())).thenReturn(Optional.empty());

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(0));

            verifyNoInteractions(gitLabGroupSyncService, setupProvider);
        }

        @Test
        void shouldSkipNullToken() {
            when(credentials.findActiveBearerToken(anyLong(), eq(IntegrationKind.GITLAB)))
                    .thenReturn(Optional.empty());

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verifyNoInteractions(gitLabGroupSyncService);
        }

        @Test
        void shouldSkipBlankToken() {
            when(credentials.findActiveBearerToken(anyLong(), eq(IntegrationKind.GITLAB)))
                    .thenReturn(Optional.of(new BearerToken("   ", null)));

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
    class InitializeToken {

        @BeforeEach
        void provideSetup() {
            when(setupProvider.getIfAvailable()).thenReturn(setup);
        }

        @Test
        void shouldContinueWhenTokenRotationFails() {
            doThrow(new RuntimeException("rotation failed")).when(setup).rotateTokenIfNeeded(1L);
            Repository found = createRepo("my-group/project-a");
            stubDiscovery(GitLabSyncResult.completed(List.of(found), 1, 0, 0));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completedWithWarnings(1));

            verify(repositoryMonitors).monitorAll(workspace, List.of(found));
        }

        @Test
        void shouldInspectTheTokenButNotDiscoverProjectsWhileTheCredentialIsRefused() {
            when(sources.findActive(1L))
                    .thenReturn(Optional.of(gitLab(11L, 42L, "https://gitlab.com", new Health(true, false))));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(setup).rotateTokenIfNeeded(1L);
            verifyNoInteractions(gitLabGroupSyncService);
        }
    }

    @Nested
    class InitializeDiscovery {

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

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(2));

            assertThat(workspace.getOrganizationId()).isEqualTo(organization.getId());

            verify(repositoryMonitors).monitorAll(workspace, repos);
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

            verify(repositoryMonitors).monitorAll(workspace, List.of(found));
        }

        @Test
        void shouldNotCreateMonitorsWhenSyncReturnsEmpty() {
            GitLabSyncResult emptyResult = GitLabSyncResult.completed(Collections.emptyList(), 1, 0, 0);

            when(setupProvider.getIfAvailable()).thenReturn(null);
            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(emptyResult);

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.completed(0));

            verify(repositoryMonitors, never()).monitorAll(any(), any());
            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
        }

        @Test
        void shouldSkipDiscoveryWhenSyncServiceUnavailable() {
            when(setupProvider.getIfAvailable()).thenReturn(null);
            groupSyncService = null;

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(any(), any());
        }

        @Test
        void shouldCompleteInitializationWhenProjectDiscoveryFails() {
            when(setupProvider.getIfAvailable()).thenReturn(null);
            when(gitLabGroupSyncService.syncGroupProjects(anyLong(), any(), any()))
                    .thenThrow(new RuntimeException("GraphQL timeout"));

            assertThat(initService().initialize(workspace)).isEqualTo(SyncResult.abortedError(0));

            verify(repositoryMonitors, never()).monitorAll(any(), any());
        }

        @Test
        void shouldPropagateMonitorFailureRatherThanDowngradeItToWarnings() {
            List<Repository> repos = List.of(createRepo("my-group/project-a"));
            stubDiscovery(GitLabSyncResult.completed(repos, 1, 0, 0));
            when(repositoryMonitors.monitorAll(workspace, repos))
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
            workspace.setOrganizationId(existingOrg.getId());

            List<Repository> repos = List.of(createRepo("my-group/project-a"));
            GitLabSyncResult syncResult = GitLabSyncResult.completed(repos, 1, 0, 0);
            when(setupProvider.getIfAvailable()).thenReturn(null);
            when(gitLabGroupSyncService.syncGroupProjects(eq(1L), eq("my-group/subgroup"), any()))
                    .thenReturn(syncResult);

            initService().initialize(workspace);

            verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), any());
        }
    }

    @Nested
    class InitializeAsync {

        @Test
        void shouldSubmitToExecutor() {
            initService().initializeAsync(1L);

            verify(monitoringExecutor).execute(any(Runnable.class));
        }

        @Test
        void shouldRunSync() {
            executeSubmittedTasksSynchronously();
            when(workspaceLookup.find(1L)).thenReturn(Optional.of(workspace));

            initService().initializeAsync(1L);

            verify(dataSyncTrigger).syncAllRepositories(1L);
        }

        @Test
        void shouldSkipWhenNotFound() {
            executeSubmittedTasksSynchronously();
            when(workspaceLookup.find(99L)).thenReturn(Optional.empty());

            initService().initializeAsync(99L);

            verifyNoInteractions(dataSyncTrigger);
        }
    }

    @Nested
    class LinkWorkspaceToOrganization {

        @Test
        void shouldSkipWhenAlreadyLinked() {
            Organization existingOrg = new Organization();
            existingOrg.setId(5L);
            workspace.setOrganizationId(existingOrg.getId());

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

            initService().linkWorkspaceToOrganization(workspace);

            verify(workspaces).linkOrganization(1L, 10L);

            // In-memory reference must be updated too, for subsequent init phases in the same call.
            assertThat(workspace.getOrganizationId()).isEqualTo(organization.getId());
        }

        @Test
        void shouldNotLinkWhenNotFound() {
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.empty());

            initService().linkWorkspaceToOrganization(workspace);

            verify(workspaces, never()).linkOrganization(anyLong(), anyLong());
        }

        @Test
        void shouldNotLinkWhenWorkspaceDeleted() {
            Organization organization = new Organization();
            ReflectionTestUtils.setField(organization, "id", 10L);
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId("my-group/subgroup", CONNECTED_PROVIDER_ID))
                    .thenReturn(Optional.of(organization));
            when(workspaceLookup.find(1L)).thenReturn(Optional.empty());

            initService().linkWorkspaceToOrganization(workspace);

            verify(workspaces, never()).linkOrganization(anyLong(), anyLong());
        }
    }
}
