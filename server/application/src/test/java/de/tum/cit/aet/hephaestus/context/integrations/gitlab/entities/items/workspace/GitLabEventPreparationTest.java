package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException.WorkspacePaused;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedJson;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.Credential;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture.Sender;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class GitLabEventPreparationTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final String ORIGIN = "https://gitlab.fixture.invalid";
    private static final String GROUP = "course.fixture.invalid/workshop";
    private static final String RENAMED_GROUP = "course.fixture.invalid/renamed";
    private static final long CONNECTION_ID = 7L;
    private static final long WORKSPACE_ID = 3L;
    private static final long GROUP_ID = 42L;
    private static final long PROVIDER_ID = 5L;
    private static final long PROJECT_A = 100L;
    private static final long PROJECT_B = 200L;
    private static final long GENERATION = 4;

    private final ConnectionLocks locks = mock(ConnectionLocks.class);
    private final ActiveConnections sources = mock(ActiveConnections.class, CALLS_REAL_METHODS);
    private final WorkspaceLookup workspaces = mock(WorkspaceLookup.class);
    private GitLabProofFixture proof;

    private final IdentityProviderLookup identityProviders = mock(IdentityProviderLookup.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ConnectedProjectRepository connected = mock(ConnectedProjectRepository.class);
    private final WorkspaceScopeFilter scopeFilter = mock(WorkspaceScopeFilter.class);
    private final GitLabRepositoryMonitors repositoryMonitors = mock(GitLabRepositoryMonitors.class);
    private final GitLabProjectSyncService projectSync = mock(GitLabProjectSyncService.class);
    private final ProjectObservationStore observations = mock(ProjectObservationStore.class);
    private final UnusedRepositories unusedRepositories = mock(UnusedRepositories.class);
    private final GroupReads groupReads = mock(GroupReads.class);
    private final GitLabUserService userService = mock(GitLabUserService.class);
    private final SyncTargetProvider syncTargets = mock(SyncTargetProvider.class);
    private final Workspace workspace = new Workspace();
    private final IdentityProvider provider = new IdentityProvider();
    private GitLabEventPreparation.AdmittedRoute route;

    private final List<GitLabProjectResponse> reportedProjects = new ArrayList<>();
    private final List<Project> permittedRepositories = new ArrayList<>();
    private final List<ConnectedProject> originalMonitors = new ArrayList<>();
    private GitLabEventPreparation preparation;
    private GitLabRouteWrites routeWrites;
    private GitLabProjectAdmission.ConnectionRead originalConnection = new GitLabProjectAdmission.ConnectionRead(
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITLAB, 0L, 0L),
            WORKSPACE_ID,
            PROVIDER_ID,
            ORIGIN + "/",
            GROUP,
            Map.of());

    @BeforeEach
    void setUp() {
        when(projectAdmission.captureConnection(WORKSPACE_ID, PROVIDER_ID, CONNECTION_ID))
                .thenAnswer(invocation -> Optional.of(originalConnection));
        lenient()
                .when(projectAdmission.beginRepositoryReads(any()))
                .thenReturn(new RepositoryReads(WORKSPACE_ID, PROVIDER_ID, Instant.EPOCH, Map.of()));
        lenient().when(projectAdmission.held(any())).thenReturn(true);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        var routeHold = new GitLabRouteHold(workspaces, sources, scopeFilter);
        var states = mock(WorkspaceSummaryQuery.class);
        when(states.findState(WORKSPACE_ID))
                .thenAnswer(call -> Optional.of(new WorkspaceSummaryQuery.WorkspaceState(
                        WORKSPACE_ID,
                        "team",
                        workspace.getStatus().name(),
                        workspace.getStatus() == WorkspaceStatus.ACTIVE)));
        var scope = mock(WorkspaceEventScope.class);
        when(scope.admitted(WORKSPACE_ID))
                .thenAnswer(
                        call -> Optional.of(new WorkspaceEventScope.Admitted(WORKSPACE_ID, workspace.getAccountLogin()))
                                .filter(team -> GROUP.equals(team.accountLogin())
                                        || RENAMED_GROUP.equals(team.accountLogin())));
        proof = GitLabProofFixture.using(
                locks,
                sources,
                states,
                scope,
                ORIGIN + "/",
                new ObjectMapper(),
                new TransactionTemplate(transactionManager));
        routeWrites = new GitLabRouteWrites(
                routeHold,
                proof.holds(),
                projects,
                connected,
                repositoryMonitors,
                projectSync,
                syncTargets,
                transactionManager,
                projectAdmission,
                observations,
                unusedRepositories,
                mock(ApplicationEventPublisher.class));
        preparation = new GitLabEventPreparation(
                proof.holds(),
                sources,
                identityProviders,
                projects,
                groupReads,
                userService,
                transactionManager,
                projectAdmission,
                routeWrites);

        provider.setId(PROVIDER_ID);
        provider.setType(IdentityProviderType.GITLAB);
        provider.setServerUrl(ORIGIN + "/");
        when(identityProviders.findId(IdentityProviderType.GITLAB, ORIGIN))
                .thenReturn(Optional.of(Objects.requireNonNull(provider.getId())));
        ReflectionTestUtils.setField(workspace, "id", WORKSPACE_ID);
        workspace.setAccountLogin(GROUP);
        when(workspaces.find(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        when(projectAdmission.followed(eq(WORKSPACE_ID), eq(CONNECTION_ID), anyLong()))
                .thenReturn(true);
        activeConnection(CONNECTION_ID, ORIGIN);
        var reference = Objects.requireNonNull(proof.prove(WORKSPACE_ID, NEUTRAL_EVENT, webhook()));
        route = new GitLabEventPreparation.AdmittedRoute(
                CONNECTION_ID, WORKSPACE_ID, PROVIDER_ID, GROUP_ID, GROUP, reference);
        clearInvocations(locks, sources, workspaces, scopeFilter);
    }

    @Test
    void refusesToPrepareAnotherBodyWithTheSameProof() {
        String body = "{\"object_kind\":\"issue\",\"project_id\":42}";
        var verified = (VerifiedJson) Objects.requireNonNull(proof.prove(WORKSPACE_ID, body, webhook()));
        assertThat(verified.content()).isEqualTo(body);
        assertThat(verified.payload().path("project_id").asLong()).isEqualTo(42);
        assertThat(verified.toString()).doesNotContain("project_id");
        var delivery = new Event("gitlab", "issue", WORKSPACE_ID, Instant.EPOCH, "{}", verified, CONNECTION_ID);
        assertThat(preparation.prepare(delivery, EventSteps.untracked(), Answer.Done::new))
                .isInstanceOf(Answer.Skipped.class);
    }

    /** The workspace's active GitLab connection, as the lock and the read under it find it. */
    private void activeConnection(long connectionId, String serverUrl) {
        lenient()
                .when(locks.holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, connectionId))
                .thenReturn(Optional.of(new LockedConnection(
                        new ConnectionFencingToken(connectionId, IntegrationKind.GITLAB, GENERATION, 0), 0)));
        lenient()
                .when(sources.findActive(WORKSPACE_ID, connectionId))
                .thenAnswer(call -> Optional.of(withAccountPath(
                        gitLab(connectionId, GROUP_ID, serverUrl),
                        Objects.requireNonNull(workspace.getAccountLogin()))));
    }

    private void workspaceIs(WorkspaceStatus status) {
        ReflectionTestUtils.setField(workspace, "status", status);
    }

    private void noActiveConnection() {
        when(locks.holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID))
                .thenReturn(Optional.empty());
    }

    @Nested
    class Route {

        @Test
        void shouldHandleWithTheSignedRouteWhenItMatchesTheActiveConnection() {
            AtomicReference<GitLabEventPreparation.@Nullable AdmittedRoute> seen = new AtomicReference<>();

            boolean admitted = admit(
                    WORKSPACE_ID,
                    new Message(NEUTRAL_EVENT, webhook()),
                    () -> seen.set(GitLabEventPreparation.current().orElseThrow()));

            assertThat(admitted).isTrue();
            assertThat(seen.get()).isEqualTo(route);
            assertThat(GitLabEventPreparation.current()).isEmpty();
            verify(locks, times(2)).holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID);
        }

        @Test
        void shouldNotAdmitARouteThatNoLongerMatches() {
            assertNotAdmitted(WORKSPACE_ID, webhook(4L, ORIGIN, GROUP_ID, null, GENERATION));
            assertNotAdmitted(WORKSPACE_ID, webhook(WORKSPACE_ID, ORIGIN, 43L, null, GENERATION));
            assertNotAdmitted(4L, webhook());

            assertNotAdmitted(WORKSPACE_ID, webhook(WORKSPACE_ID, ORIGIN, GROUP_ID, null, 3L));

            noActiveConnection();
            assertNotAdmitted(WORKSPACE_ID, webhook());
            activeConnection(CONNECTION_ID + 1, ORIGIN);
            assertNotAdmitted(WORKSPACE_ID, webhook());
        }

        @Test
        void shouldFailTheDeliveryWhenTheGroupGetsAnotherPathBeforeTheWrite() {
            assertThatThrownBy(() -> admit(WORKSPACE_ID, new Message(NEUTRAL_EVENT, webhook()), () -> {
                        workspace.setAccountLogin(RENAMED_GROUP);
                        routeWrites.holdActive(route);
                    }))
                    .isInstanceOf(ConnectionEndedException.class);
        }

        @Test
        void shouldHoldAnEventThatAnEarlierVersionStoredWithoutNamingItsRegistration() {
            Runnable handling = mock(Runnable.class);
            var event = new Message(NEUTRAL_EVENT, null);

            assertThatThrownBy(() -> admit(WORKSPACE_ID, event, handling)).isInstanceOf(GitLabProofFixture.UNPROVEN);

            verify(handling, never()).run();

            verifyNoInteractions(locks);
        }

        @Test
        void shouldNotAdmitAProjectHooksEventAboutAnotherProject() {
            var hookOfB = webhook(WORKSPACE_ID, ORIGIN, GROUP_ID, PROJECT_B, GENERATION);

            assertNotAdmitted(workEvent(PROJECT_A, GROUP + "/a"), WORKSPACE_ID, hookOfB);

            verify(projectAdmission, never()).captureConnection(anyLong(), anyLong(), anyLong());
        }

        @Test
        void shouldFailTheDeliveryWhenTheTokenThatReadGitLabForItWasReplaced() {
            when(projectAdmission.held(originalConnection)).thenReturn(false);

            // The inbox tries an event again after a failed attempt; an acknowledged one is lost.
            assertThatThrownBy(() -> admit(
                            WORKSPACE_ID, new Message(NEUTRAL_EVENT, webhook()), () -> routeWrites.holdActive(route)))
                    .isInstanceOf(ConnectionEndedException.class);
            Runnable handling = mock(Runnable.class);
            assertThatThrownBy(() ->
                            admit(WORKSPACE_ID, new Message(workEvent(PROJECT_A, GROUP + "/p"), webhook()), handling))
                    .isInstanceOf(ConnectionEndedException.class);
            verify(handling, never()).run();

            // A disconnect ends the route with the token, and the event with both.
            noActiveConnection();
            assertThat(routeWrites.holdActive(route, originalConnection)).isFalse();
        }

        @Test
        void shouldKeepTheDeliveryForTheInboxWhenTheWorkspaceIsSuspended() {
            Runnable suspendedMeanwhile = () -> {
                workspaceIs(WorkspaceStatus.SUSPENDED);
                routeWrites.holdActive(route);
            };
            assertThatThrownBy(() -> admit(WORKSPACE_ID, new Message(NEUTRAL_EVENT, webhook()), suspendedMeanwhile))
                    .as("the workspace was suspended while the handler ran")
                    .isInstanceOf(WorkspacePaused.class);

            Runnable handling = mock(Runnable.class);
            assertThatThrownBy(() -> admit(WORKSPACE_ID, new Message(NEUTRAL_EVENT, webhook()), handling))
                    .as("the workspace was suspended after a server claimed the event")
                    .isInstanceOf(WorkspacePaused.class);
            verify(handling, never()).run();

            workspaceIs(WorkspaceStatus.PURGED);
            assertNotAdmitted(WORKSPACE_ID, webhook());
        }

        @Test
        void shouldNotAdmitTheSameGroupPathOnAnotherInstance() {
            activeConnection(CONNECTION_ID, "https://gitlab.example.com");
            assertNotAdmitted(
                    WORKSPACE_ID, webhook(WORKSPACE_ID, "https://gitlab.example.com", GROUP_ID, null, GENERATION));
            assertNotAdmitted(WORKSPACE_ID, webhook());
        }

        @Test
        void shouldLetAFailedLookupPropagateSoTheDeliveryIsRedelivered() {
            doThrow(new IllegalStateException("database unavailable"))
                    .when(locks)
                    .holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID);
            Runnable handling = mock(Runnable.class);

            assertThatThrownBy(() -> admit(WORKSPACE_ID, new Message(NEUTRAL_EVENT, webhook()), handling))
                    .hasMessage("database unavailable");
            verify(handling, never()).run();
        }
    }

    @Nested
    class ProjectDeliveries {

        @Test
        void shouldNotMoveAnotherGroupsProjectNamedByItsIdUnderAConnectedPath() {
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_B))
                    .thenReturn(Optional.of(repository(PROJECT_B, "other-group/b")));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_B))
                    .thenReturn(Optional.of(reported(PROJECT_B, "other-group/b")));

            assertProjectNotAdmitted(projectEvent("project_rename", PROJECT_B, GROUP + "/a"));
            assertProjectNotAdmitted(projectEvent("project_transfer", PROJECT_B, GROUP + "/a"));
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
            verify(syncTargets, never()).reconcileSyncTargetIdentity(anyLong(), any(), any());
            verify(syncTargets, never()).removeSyncTarget(anyLong());
        }

        @Test
        void shouldNotAdmitWorkThatNamesAnotherProjectByIdUnderAConnectedPath() {
            when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, GROUP + "/a"))
                    .thenReturn(Optional.of(repository(PROJECT_A, GROUP + "/a")));
            when(projectSync.fetchProject(WORKSPACE_ID, GROUP + "/a"))
                    .thenReturn(Optional.of(reported(PROJECT_A, GROUP + "/a")));

            assertProjectNotAdmitted(workEvent(PROJECT_B, GROUP + "/a"));
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
        }

        @Test
        void shouldAdmitWorkOnAProjectThisWorkspaceMonitorsWithoutAskingGitLab() {
            var monitored = repository(PROJECT_A, GROUP + "/a");
            when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, GROUP + "/a"))
                    .thenReturn(Optional.of(monitored));
            connects(GROUP + "/a");

            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(monitored));
            assertProjectAdmitted(workEvent(PROJECT_A, GROUP + "/a"));
            verify(projectSync, never()).fetchProject(anyLong(), anyString());
            verify(groupReads, never()).refreshGroupPath(anyLong());
        }

        @Test
        void shouldHandleWorkUnderThePathThatTheGroupHasNow() {
            String path = RENAMED_GROUP + "/a";
            Project project = repository(PROJECT_A, path);
            permittedRepositories.add(project);
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(project));
            when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, path)).thenReturn(Optional.of(project));
            connects(path);
            when(groupReads.refreshGroupPath(WORKSPACE_ID)).thenAnswer(invocation -> {
                workspace.setAccountLogin(RENAMED_GROUP);
                return true;
            });
            installOriginalPermits();
            AtomicReference<GitLabEventPreparation.@Nullable AdmittedRoute> seen = new AtomicReference<>();

            boolean admitted = admit(
                    WORKSPACE_ID,
                    new Message(workEvent(PROJECT_A, path), webhook()),
                    () -> seen.set(GitLabEventPreparation.current().orElseThrow()));

            assertThat(admitted).isTrue();
            var expected = Objects.requireNonNull(proof.prove(WORKSPACE_ID, workEvent(PROJECT_A, path), webhook()));
            assertThat(seen.get())
                    .isEqualTo(new GitLabEventPreparation.AdmittedRoute(
                            CONNECTION_ID, WORKSPACE_ID, PROVIDER_ID, GROUP_ID, RENAMED_GROUP, expected));
            verify(syncTargets, never()).recordRepositoryLoss(any());
            assertNothingRemoved();
        }

        @Test
        void shouldSkipWorkOutsideThePathOfTheGroupWithoutAnotherRead() {
            when(groupReads.refreshGroupPath(WORKSPACE_ID)).thenReturn(false);

            assertProjectNotAdmitted(workEvent(PROJECT_A, RENAMED_GROUP + "/a"));

            verify(projectSync, never()).fetchProject(anyLong(), anyString());
            verify(projectSync, never()).fetchProjectById(any(), anyLong());
        }

        @Test
        void shouldRedeliverWhenGitLabCannotReportThePathOfTheGroup() {
            when(groupReads.refreshGroupPath(WORKSPACE_ID)).thenThrow(new IllegalStateException("GitLab unavailable"));
            Runnable handling = mock(Runnable.class);

            assertThatThrownBy(() -> admit(
                            WORKSPACE_ID, new Message(workEvent(PROJECT_A, RENAMED_GROUP + "/a"), webhook()), handling))
                    .hasMessage("GitLab unavailable");

            verify(handling, never()).run();
        }

        @Test
        void shouldNotResumeMonitoringAProjectMovedOutWhenWorkStillNamesItsOldPath() {
            // The shared row keeps the old path after the move; this workspace no longer monitors it.
            when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, GROUP + "/a"))
                    .thenReturn(Optional.of(repository(PROJECT_A, GROUP + "/a")));
            when(projectSync.fetchProject(WORKSPACE_ID, GROUP + "/a"))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")))
                    .thenReturn(Optional.empty());

            assertProjectNotAdmitted(workEvent(PROJECT_A, GROUP + "/a"));
            assertProjectNotAdmitted(workEvent(PROJECT_A, GROUP + "/a"));
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
            verify(repositoryMonitors, never()).monitorAllowed(any(), anyLong(), any());
        }

        @Test
        void shouldStoreANewNestedProjectAsGitLabReportsItBeforeItsFirstWork() {
            GitLabProjectResponse nested = reported(PROJECT_A, GROUP + "/sub/new");
            Project stored = repository(PROJECT_A, GROUP + "/sub/new");
            when(projectSync.fetchProject(WORKSPACE_ID, GROUP + "/sub/new")).thenReturn(Optional.of(nested));
            when(projectSync.persistProject(eq(nested), anyLong(), any())).thenReturn(Optional.of(stored));
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(stored));

            assertProjectAdmitted(workEvent(PROJECT_A, GROUP + "/sub/new"));
            verify(repositoryMonitors).monitorAllowed(workspace, CONNECTION_ID, List.of(stored));
            assertProjectNotAdmitted(workEvent(PROJECT_A, "course.fixture.invalid/workshop-other/a"));
            assertProjectNotAdmitted(workEvent(PROJECT_A, GROUP + "/hidden"));
        }

        @Test
        void shouldRedeliverWhenGitLabCannotAnswer() {
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenThrow(new IllegalStateException("GitLab unavailable"));
            Runnable handling = mock(Runnable.class);

            assertThatThrownBy(() -> admit(
                            WORKSPACE_ID,
                            new Message(projectEvent("project_destroy", PROJECT_A, GROUP + "/a"), webhook()),
                            handling))
                    .hasMessage("GitLab unavailable");
            verify(handling, never()).run();
            verify(syncTargets, never()).removeSyncTarget(anyLong());
        }

        @Test
        void shouldFollowThePathGitLabReportsNotTheOneAStaleRenameNames() {
            GitLabProjectResponse current = reported(PROJECT_A, GROUP + "/sub/current");
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A)).thenReturn(Optional.of(current));
            Project stored = repository(PROJECT_A, GROUP + "/sub/current");
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(stored));
            when(projectSync.persistProject(eq(current), anyLong(), any())).thenReturn(Optional.of(stored));

            assertProjectAdmitted(projectEvent("project_rename", PROJECT_A, GROUP + "/stale"));
            verify(repositoryMonitors).monitorAllowed(workspace, CONNECTION_ID, List.of(stored));
        }

        @Test
        void shouldStopPublicationWhenProjectEventConfirmsAccessLoss() {
            var own = monitor(60L);
            own.setNativeId(PROJECT_A);
            when(connected.findByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE_ID, CONNECTION_ID, PROJECT_A))
                    .thenReturn(Optional.of(own));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenThrow(new RepositoryNotFoundOnGitProviderException("course/project"));
            assertProjectNotAdmitted(projectEvent("project_update", PROJECT_A, GROUP + "/a"));
            verify(syncTargets).recordRepositoryLoss(any());
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"missing", "public", "retry", "rotated"})
        void shouldUseTheIndependentPublicResultForSharedAccess(String result) {
            String path = GROUP + "/a";
            var project = repository(PROJECT_A, path);
            var own = monitor(55L, path);
            own.setNativeId(PROJECT_A);
            var credential = new Credential(CONNECTION_ID, 1, 1, 1L);
            var before =
                    new ReadersRead(WORKSPACE_ID, own.getId(), PROJECT_A, PROVIDER_ID, 1, Instant.EPOCH, credential);
            var afterCredential = result.equals("rotated") ? new Credential(CONNECTION_ID, 2, 1, 2L) : credential;
            var after = new ReadersRead(
                    WORKSPACE_ID, own.getId(), PROJECT_A, PROVIDER_ID, 1, Instant.EPOCH, afterCredential);
            when(projectAdmission.beginRepositoryReads(any()))
                    .thenReturn(
                            new RepositoryReads(
                                    WORKSPACE_ID, PROVIDER_ID, Instant.EPOCH, Map.of(PROJECT_A, before), credential),
                            new RepositoryReads(
                                    WORKSPACE_ID,
                                    PROVIDER_ID,
                                    Instant.EPOCH,
                                    Map.of(PROJECT_A, after),
                                    afterCredential));
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(project));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenThrow(new RepositoryNotFoundOnGitProviderException("course/project"));
            when(observations.databaseTime()).thenReturn(Instant.EPOCH);
            when(projectSync.isPublicProjectMissing(ORIGIN + "/", PROJECT_A)).thenAnswer(invocation -> {
                if (result.equals("retry")) throw new IllegalStateException("Public project check unavailable");
                return !result.equals("public");
            });

            String body = projectEvent("project_destroy", PROJECT_A, path);
            assertProjectNotAdmitted(body);
            verify(syncTargets).recordRepositoryLoss(before);
            verify(syncTargets, never()).removeSyncTarget(anyLong());
            verify(observations, times(result.equals("missing") ? 1 : 0))
                    .restrictPublicAccess(PROVIDER_ID, PROJECT_A, Instant.EPOCH);
        }

        @Test
        void shouldDisconnectAProjectMovedOutOfTheGroup() {
            ConnectedProject first = monitor(60L);
            first.setNativeId(PROJECT_A);
            when(connected.findByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE_ID, CONNECTION_ID, PROJECT_A))
                    .thenReturn(Optional.of(first));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")));
            groupIsNowAt(GROUP);

            assertProjectNotAdmitted(projectEvent("project_transfer", PROJECT_A, "elsewhere/a"));
            verify(syncTargets).removeSyncTarget(60L);
        }

        @ParameterizedTest
        @ValueSource(strings = {"project_update", "project_rename", "project_transfer", "project_destroy"})
        void shouldKeepAProjectWhoseGroupHasAnotherPathNow(String event) {
            monitored(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "course.fixture.invalid/Renamed/sub/a")));
            groupIsNowAt("course.fixture.invalid/renamed");

            assertProjectNotAdmitted(projectEvent(event, PROJECT_A, "course.fixture.invalid/renamed/sub/a"));

            assertNothingRemoved();
        }

        @Test
        void shouldKeepAProjectWhenGitLabReportsNoGroupForTheId() {
            monitored(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")));
            when(groupReads.fetchGroup(WORKSPACE_ID, GROUP_ID)).thenReturn(Optional.empty());

            assertProjectNotAdmitted(projectEvent("project_transfer", PROJECT_A, "elsewhere/a"));

            assertNothingRemoved();
        }

        @Test
        void shouldKeepAProjectWhosePathChangesWhileTheGroupIsRead() {
            monitored(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")))
                    .thenReturn(Optional.of(reported(PROJECT_A, GROUP + "/a")));
            groupIsNowAt(GROUP);

            assertProjectNotAdmitted(projectEvent("project_transfer", PROJECT_A, "elsewhere/a"));

            assertNothingRemoved();
        }

        @Test
        void shouldRedeliverWhenGitLabCannotAnswerForTheGroup() {
            monitored(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")));
            when(groupReads.fetchGroup(WORKSPACE_ID, GROUP_ID))
                    .thenThrow(new IllegalStateException("GitLab unavailable"));
            installOriginalPermits();
            String transfer = projectEvent("project_transfer", PROJECT_A, "elsewhere/a");

            assertThatThrownBy(() -> admit(WORKSPACE_ID, new Message(transfer, webhook()), () -> {}))
                    .hasMessage("GitLab unavailable");

            assertNothingRemoved();
        }

        @ParameterizedTest
        @ValueSource(strings = {"project_update", "project_rename", "project_transfer"})
        void shouldRecordAccessLossWhenGitLabDoesNotListTheProject(String event) {
            monitored(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A)).thenReturn(Optional.empty());

            assertProjectNotAdmitted(projectEvent(event, PROJECT_A, GROUP + "/a"));

            verify(syncTargets).recordRepositoryLoss(any());
            assertNothingRemoved();
        }

        private void monitored(long nativeId) {
            var own = monitor(60L);
            own.setNativeId(nativeId);
            when(connected.findByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE_ID, CONNECTION_ID, nativeId))
                    .thenReturn(Optional.of(own));
        }

        private void groupIsNowAt(String path) {
            when(groupReads.fetchGroup(WORKSPACE_ID, GROUP_ID))
                    .thenReturn(Optional.of(new GitLabDescendantGroupResponse(
                            "gid://gitlab/Group/" + GROUP_ID, path, "group", null, null, null, null)));
        }

        private void assertNothingRemoved() {
            verify(syncTargets, never()).removeSyncTarget(anyLong());
            verify(unusedRepositories, never()).deleteIfUnused(anyLong());
        }

        @Test
        void shouldOnlyStopMonitoringAProjectGitLabReportsElsewhereOrAsDeleted() {
            var own = monitor(56L, GROUP + "/a");
            own.setNativeId(PROJECT_A);
            when(connected.findByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE_ID, CONNECTION_ID, PROJECT_A))
                    .thenReturn(Optional.of(own));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")))
                    .thenReturn(Optional.of(reported(PROJECT_A, "elsewhere/a")))
                    .thenReturn(Optional.empty());
            groupIsNowAt(GROUP);

            // A destroy event for a project that was only moved, then one GitLab no longer reports to this connection.
            assertProjectNotAdmitted(projectEvent("project_destroy", PROJECT_A, GROUP + "/a"));
            assertProjectNotAdmitted(projectEvent("project_destroy", PROJECT_A, GROUP + "/a"));
            verify(syncTargets, times(2)).removeSyncTarget(56L);
            verify(projectSync, never()).isPublicProjectMissing(any(), anyLong());
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
            verify(projects, never()).delete(any());
        }

        /** The removal waits for its lock before the restriction holds the repository row. */
        @Test
        void shouldLockTheRemovalBeforeTheRepositoryIsRestrictedWhenGitLabNoLongerReportsTheProject() {
            String path = GROUP + "/a";
            var project = repository(PROJECT_A, path);
            var own = monitor(55L, path);
            own.setNativeId(PROJECT_A);
            when(connected.findByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE_ID, CONNECTION_ID, PROJECT_A))
                    .thenReturn(Optional.of(own));
            var credential = new Credential(CONNECTION_ID, 1, 1, 1L);
            var read = new ReadersRead(WORKSPACE_ID, own.getId(), PROJECT_A, PROVIDER_ID, 1, Instant.EPOCH, credential);
            when(projectAdmission.beginRepositoryReads(any()))
                    .thenReturn(new RepositoryReads(
                            WORKSPACE_ID, PROVIDER_ID, Instant.EPOCH, Map.of(PROJECT_A, read), credential));
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(project));
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A)).thenReturn(Optional.empty());
            when(observations.databaseTime()).thenReturn(Instant.EPOCH);
            when(projectSync.isPublicProjectMissing(ORIGIN + "/", PROJECT_A)).thenReturn(true);

            assertProjectNotAdmitted(projectEvent("project_destroy", PROJECT_A, path));

            var order = inOrder(unusedRepositories, observations, syncTargets);
            order.verify(unusedRepositories).lockForRemoval(List.of(PROJECT_A));
            order.verify(observations).restrictPublicAccess(PROVIDER_ID, PROJECT_A, Instant.EPOCH);
            order.verify(syncTargets).removeSyncTarget(55L);
            order.verify(unusedRepositories).deleteIfUnused(PROJECT_A);
        }

        @Test
        void shouldKeepAnotherProjectsMonitorWhenOnlyTheEventNamesItsPath() {
            var own = monitor(57L, GROUP + "/a");
            own.setNativeId(PROJECT_A);
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_B))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(reported(PROJECT_B, "other-group/b")));
            String forged = """
                    {"event_name":"project_transfer","project_id":%d,"path_with_namespace":"other-group/b",\
                "old_path_with_namespace":"%s/a"}\
                """.formatted(PROJECT_B, GROUP);

            assertProjectNotAdmitted(forged);
            assertProjectNotAdmitted(forged);
            verify(syncTargets, never()).removeSyncTarget(anyLong());
            verify(syncTargets, never()).reconcileSyncTargetIdentity(anyLong(), any(), any());
        }

        @Test
        void shouldWriteNothingWhenTheConnectionLeavesBetweenGitLabsAnswerAndTheWrite() {
            GitLabProjectResponse current = reported(PROJECT_A, GROUP + "/a");
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A)).thenReturn(Optional.of(current));
            // Active when the route is resolved, disconnected by the time the reported project would be stored.
            var held = Optional.of(new LockedConnection(
                    new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITLAB, GENERATION, 0), 0));
            when(locks.holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID))
                    .thenReturn(held)
                    .thenReturn(held)
                    .thenReturn(Optional.empty());

            assertProjectNotAdmitted(projectEvent("project_create", PROJECT_A, GROUP + "/a"));
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
        }

        @Test
        void shouldWriteNothingWhenTheConnectionReconnectsBetweenGitLabsAnswerAndTheWrite() {
            GitLabProjectResponse current = reported(PROJECT_A, GROUP + "/a");
            when(projectSync.fetchProjectById(WORKSPACE_ID, PROJECT_A)).thenReturn(Optional.of(current));
            // The connection is active with the same group at both times. Only its lifecycle changed.
            var held = Optional.of(new LockedConnection(
                    new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITLAB, GENERATION, 0), 0));
            when(locks.holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID))
                    .thenReturn(held)
                    .thenReturn(held)
                    .thenReturn(Optional.of(new LockedConnection(
                            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITLAB, GENERATION + 1, 0), 0)));

            assertProjectNotAdmitted(projectEvent("project_create", PROJECT_A, GROUP + "/a"));
            verify(projectSync, never()).persistProject(any(), anyLong(), any());
        }
    }

    @Nested
    class Identity {

        /**
         * A note names its own author and its parent's, who for an edit are not the user who acted. Each profile is
         * fetched once (#6206).
         */
        @Test
        void shouldFetchTheProfilesOfTheAuthorsThatANoteNames() {
            String note = """
                    {"object_kind":"note","user":{"id":9},"object_attributes":{"author_id":7},
                "issue":{"author_id":6},"merge_request":{"author_id":8}}\
                """;

            assertThat(admit(WORKSPACE_ID, new Message(note, webhook()), () -> {}))
                    .isTrue();

            verify(userService).fetchCanonicalUsers(WORKSPACE_ID, List.of(9L, 7L, 6L, 8L));
        }

        @Test
        void shouldFetchAProfileOnceWhenThePayloadNamesItTwice() {
            String note = """
                    {"object_kind":"note","user":{"id":9},"object_attributes":{"author_id":9},
                "merge_request":{"author_id":7}}\
                """;

            assertThat(admit(WORKSPACE_ID, new Message(note, webhook()), () -> {}))
                    .isTrue();

            verify(userService).fetchCanonicalUsers(WORKSPACE_ID, List.of(9L, 7L));
        }

        @Test
        void shouldStoreTheUserGitLabReportsWhateverThePayloadClaims() {
            GitLabUserLookup canonical =
                    new GitLabUserLookup("gid://gitlab/User/9", "alice", "Alice", null, ORIGIN + "/alice", null, null);
            when(userService.fetchCanonicalUsers(WORKSPACE_ID, List.of(9L))).thenReturn(Map.of(9L, canonical));
            ProviderUserRepository users = mock(ProviderUserRepository.class);
            when(users.tryAcquireLoginLock("alice", PROVIDER_ID)).thenReturn(true);
            var identityProviders = mock(IdentityProviderLookup.class);
            GitLabUserService realUsers = new GitLabUserService(
                    users, mock(ErasedScmPeople.class), identityProviders, mock(), mock(), mock());
            GitLabWebhookUser forged = new GitLabWebhookUser(9L, "bob", "Bob", "https://evil/avatar", "bob@evil");

            assertThat(admit(
                            WORKSPACE_ID,
                            new Message(
                                    "{\"object_kind\":\"note\",\"user\":{\"id\":9,\"username\":\"bob\"}}", webhook()),
                            () -> realUsers.findOrCreateUser(forged, PROVIDER_ID)))
                    .isTrue();

            verify(users).freeLoginConflicts("alice", 9L, PROVIDER_ID);
            verify(users, never()).freeLoginConflicts(eq("bob"), anyLong(), any());
            verify(users)
                    .upsertUser(
                            eq(9L),
                            eq(PROVIDER_ID),
                            eq("alice"),
                            eq("Alice"),
                            any(),
                            eq(ORIGIN + "/alice"),
                            any(),
                            any(),
                            isNull(),
                            isNull(),
                            isNull());
            verify(users, never())
                    .upsertUser(any(), any(), eq("bob"), any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        void shouldReportTheMembershipGitLabHoldsAndIgnoreAGroupItDoesNotReport() {
            String member = """
                {"event_name":"user_remove_from_group","group_id":%d,"user_id":9}\
                """;
            var maintainer = new GroupReads.ReportedGrant(MemberOrigin.DIRECT, "MAINTAINER", null, null);
            when(groupReads.fetchMembership(WORKSPACE_ID, GROUP, GROUP_ID, 9L))
                    .thenReturn(Optional.of(List.of(maintainer)));
            AtomicReference<GitLabEventPreparation.@Nullable ReportedMembership> seen = new AtomicReference<>();

            // A removal GitLab contradicts is handled as the access GitLab reports now.
            assertThat(admit(
                            WORKSPACE_ID,
                            new Message(member.formatted(GROUP_ID), webhook()),
                            () -> seen.set(
                                    GitLabEventPreparation.reportedMembership().orElseThrow())))
                    .isTrue();
            assertThat(seen.get())
                    .isEqualTo(new GitLabEventPreparation.ReportedMembership(GROUP_ID, List.of(maintainer)));

            // A subgroup GitLab does not report inside the connected group changes nothing.
            assertProjectNotAdmitted(member.formatted(77L));
            when(groupReads.fetchGroup(WORKSPACE_ID, 77L))
                    .thenReturn(Optional.of(new GitLabDescendantGroupResponse(
                            "gid://gitlab/Group/77", "other-group/team", "team", null, null, null, null)));
            assertProjectNotAdmitted(member.formatted(77L));
            verify(groupReads, never()).fetchMembership(any(), eq("other-group/team"), anyLong(), anyLong());
        }
    }

    @Nested
    class ProjectPolicy {

        @Test
        void shouldHandleWorkOnlyOnARepositoryOfTheInstanceThisWorkspaceMonitorsInsideTheGroup() {
            assertThat(routeWrites.admitProject(route, repository(PROJECT_A, GROUP + "-other/p")))
                    .isFalse();
            Project elsewhere = repository(PROJECT_A, GROUP + "/sub/unmonitored");
            IdentityProvider github = new IdentityProvider();
            github.setId(PROVIDER_ID + 1);
            elsewhere.setServerId(Objects.requireNonNull(github.getId()));
            assertThat(routeWrites.admitProject(route, elsewhere)).isFalse();
            // Monitoring starts only where GitLab has just reported the project, never at the handler.
            assertThat(routeWrites.admitProject(route, repository(PROJECT_A, GROUP + "/sub/unmonitored")))
                    .isFalse();
            verify(repositoryMonitors, never()).monitorAllowed(any(), anyLong(), any());
        }

        @Test
        void shouldKeepHandlingAMonitoredRepositoryTheFilterStillAllows() {
            connects(GROUP + "/selected");
            when(scopeFilter.isRepositoryAllowed(GROUP + "/selected")).thenReturn(true);

            Project selected = repository(PROJECT_A, GROUP + "/selected");
            when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, GROUP + "/selected"))
                    .thenReturn(Optional.of(selected));
            when(projects.findByServerIdAndNativeId(PROVIDER_ID, PROJECT_A)).thenReturn(Optional.of(selected));
            installOriginalPermits();
            assertThat(admit(
                            WORKSPACE_ID,
                            new Message(workEvent(PROJECT_A, GROUP + "/selected"), webhook()),
                            () -> assertThat(routeWrites.admitProject(route, selected))
                                    .isTrue()))
                    .isTrue();
            verify(repositoryMonitors, never()).monitorAllowed(any(), anyLong(), any());
        }

        @Test
        void shouldWriteNothingOnceTheConnectionLeftActive() {
            noActiveConnection();

            assertThat(routeWrites.admitProject(route, repository(PROJECT_A, GROUP + "/a")))
                    .isFalse();
            verify(locks).holdActive(WORKSPACE_ID, IntegrationKind.GITLAB, CONNECTION_ID);
            verify(repositoryMonitors, never()).monitorAllowed(any(), anyLong(), any());
        }
    }

    private static final String NEUTRAL_EVENT = """
        {"object_kind":"pipeline"}\
        """;

    private static String workEvent(long projectId, String path) {
        return """
            {"object_kind":"issue","project":{"id":%d,"path_with_namespace":"%s"}}\
            """.formatted(projectId, path);
    }

    private static String projectEvent(String eventName, long projectId, String path) {
        return """
            {"event_name":"%s","project_id":%d,"path_with_namespace":"%s"}\
            """.formatted(eventName, projectId, path);
    }

    private GitLabProjectResponse reported(long nativeId, String fullPath) {
        GitLabProjectResponse project = new GitLabProjectResponse(
                "gid://gitlab/Project/" + nativeId,
                fullPath,
                fullPath.substring(fullPath.lastIndexOf('/') + 1),
                ORIGIN + "/" + fullPath,
                null,
                "private",
                false,
                null,
                null,
                null,
                null);
        if (route.contains(fullPath)) reportedProjects.add(project);
        return project;
    }

    private void installOriginalPermits() {
        Map<String, Set<Long>> originalIds = originalMonitors.stream()
                .collect(Collectors.groupingBy(
                        monitor -> "id:" + monitor.getNativeId(),
                        Collectors.mapping(ConnectedProject::getId, Collectors.toUnmodifiableSet())));
        originalConnection = new GitLabProjectAdmission.ConnectionRead(
                new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITLAB, 0L, 0L),
                WORKSPACE_ID,
                PROVIDER_ID,
                ORIGIN + "/",
                GROUP,
                Map.copyOf(originalIds));
        for (GitLabProjectResponse project : reportedProjects) {
            GitLabAdmissionTestFixtures.discovery(
                    projectAdmission,
                    originalConnection,
                    Long.parseLong(project.id().substring(project.id().lastIndexOf('/') + 1)),
                    Objects.requireNonNull(project.fullPath()),
                    ORIGIN + "/");
        }
        for (Project repository : permittedRepositories) {
            var read = new GitLabProjectAdmission.ProjectRead(
                    originalConnection, repository.getId(), Objects.requireNonNull(repository.getNativeId()), 55L);
            when(projectAdmission.capture(originalConnection, repository)).thenReturn(Optional.of(read));
            when(projectAdmission.hold(read)).thenReturn(true);
        }
    }

    private void assertProjectAdmitted(String body) {
        installOriginalPermits();
        Runnable handling = mock(Runnable.class);
        assertThat(admit(WORKSPACE_ID, new Message(body, webhook()), handling)).isTrue();
        verify(handling).run();
    }

    private void assertProjectNotAdmitted(String body) {
        installOriginalPermits();
        assertNotAdmitted(body, WORKSPACE_ID, webhook());
    }

    private void assertNotAdmitted(long scopeId, Sender webhook) {
        assertNotAdmitted(NEUTRAL_EVENT, scopeId, webhook);
    }

    private void assertNotAdmitted(String body, long scopeId, Sender webhook) {
        Runnable handling = mock(Runnable.class);
        assertThat(admit(scopeId, new Message(body, webhook), handling)).isFalse();
        verify(handling, never()).run();
    }

    private boolean admit(@Nullable Long workspaceId, Message event, Runnable handling) {
        var reference = proof.prove(workspaceId, event.body(), event.sender());
        if (reference == null) return false;
        var delivery = new Event("gitlab", "issue", workspaceId, Instant.EPOCH, event.body(), reference, CONNECTION_ID);
        return preparation.prepare(delivery, EventSteps.untracked(), () -> {
                    handling.run();
                    return new Answer.Done();
                })
                instanceof Answer.Done;
    }

    private static Sender webhook() {
        return webhook(WORKSPACE_ID, ORIGIN, GROUP_ID, null, GENERATION);
    }

    private static Sender webhook(long workspace, String origin, long group, @Nullable Long project, long lifecycle) {
        return new Sender(workspace, origin, CONNECTION_ID, group, project, lifecycle);
    }

    private record Message(String body, @Nullable Sender sender) {}

    private Project repository(long nativeId, String nameWithOwner) {
        Project repository = new Project();
        repository.setId(nativeId);
        repository.setNativeId(nativeId);
        repository.setPathWithNamespace(nameWithOwner);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        if (route.contains(nameWithOwner)) permittedRepositories.add(repository);
        return repository;
    }

    /** The workspace connects the project at {@code path}. */
    private void connects(String path) {
        when(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        WORKSPACE_ID, CONNECTION_ID, path))
                .thenReturn(Optional.of(new ConnectedProject()));
    }

    private ConnectedProject monitor(long id) {
        ConnectedProject monitor = new ConnectedProject();
        monitor.setConnectionId(CONNECTION_ID);
        monitor.setNativeId(id);
        monitor.setId(id);
        originalMonitors.add(monitor);
        return monitor;
    }

    private ConnectedProject monitor(long id, String path) {
        ConnectedProject monitor = monitor(id);
        monitor.setPathWithNamespace(path);
        return monitor;
    }
}
