package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.MonitoredWork;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SyncedPart;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.ResourceReaderRepository;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.work.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/**
 * What {@link RepositorySyncTargets} stores: each sync vocabulary value reaches the sync scope as the part of the same
 * name. What it answers: the sessions and targets over the real {@link WorkspaceSyncTargetProvider}, as one unit.
 */
class RepositorySyncTargetsTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-12-18T10:00:00Z");
    private static final ActiveConnection GITLAB = gitLab(1L, 42L, "https://gitlab.example.com");

    private final RepositorySyncScope recorded = mock(RepositorySyncScope.class);
    private final RepositorySyncTargets targets = new RepositorySyncTargets(recorded, mock(), mock());

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private ActiveConnections sources;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private RepositorySyncTargets provider;

    @BeforeEach
    void setUp() {
        provider = new RepositorySyncTargets(scope(workspaceScopeFilter), sources, mock());
        lenient()
                .when(workspaceScopeFilter.mayMonitor(anyString(), any(), any(RepositoryToMonitor.class)))
                .thenReturn(true);
        lenient()
                .when(repositoryToMonitorRepository.findByWorkspaceId(anyLong()))
                .thenAnswer(call -> List.of(monitor(workspace(call.getArgument(0)))));
    }

    private WorkspaceSyncTargetProvider scope(WorkspaceScopeFilter filter) {
        return new WorkspaceSyncTargetProvider(
                new SyncedWorkspacesAdapter(workspaceRepository, mock()),
                mock(WorkspaceSyncStates.class),
                repositoryToMonitorRepository,
                mock(ResourceReaderRepository.class),
                mock(Removals.class),
                filter,
                sources,
                mock(RepositoryMonitorReplacement.class),
                mock(ApplicationEventPublisher.class),
                meters,
                mock(PrivacyJournal.class),
                mock(RepositoryObservationStore.class),
                mock());
    }

    private static WorkspaceScopeFilter syncOnly(
            Set<String> organizations, List<WorkspaceRepositoryExclusion> exclusions) {
        var properties = new SyncSchedulerProperties(
                7, "0 0 3 * * *", 15, null, new SyncSchedulerProperties.FilterProperties(organizations, Set.of()));
        return new WorkspaceScopeFilter(properties, new ConfiguredOrganizationFilter(properties), exclusions);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug("workspace-" + id);
        workspace.setDisplayName("Workspace " + id);
        workspace.setAccountLogin("org-" + id);
        return workspace;
    }

    /** The only repository that the workspace follows. */
    private static RepositoryToMonitor monitor(Workspace workspace) {
        long id = workspace.getId();
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(id);
        monitor.setId(id * 10);
        monitor.setNameWithOwner("org-" + id + "/repo");
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(1L);
        return monitor;
    }

    private static CredentialUnreadableException unreadable(IntegrationKind kind) {
        return new CredentialUnreadableException(50, kind, new IllegalStateException());
    }

    @ParameterizedTest
    @EnumSource(SyncType.class)
    void shouldStoreEachSyncTypeAsThePartOfTheSameName(SyncType type) {
        targets.updateSyncTimestamp(7L, type, AT);
        targets.updateScopeSyncTimestamp(2L, GITLAB.fencingToken(), type, AT);

        verify(recorded).recordSynced(7L, SyncedPart.valueOf(type.name()), AT);
        verify(recorded).recordScopeSynced(2L, GITLAB.fencingToken(), SyncedPart.valueOf(type.name()), AT);
    }

    @ParameterizedTest
    @EnumSource(SyncPass.class)
    void shouldStoreEachPassErrorOnThePassOfTheSameName(SyncPass pass) {
        targets.updateSyncError(7L, pass, "rate limited");

        verify(recorded).recordSyncError(7L, ErrorPass.valueOf(pass.name()), "rate limited");
    }

    @ParameterizedTest
    @EnumSource(SyncCursorKind.class)
    void shouldStoreEachCursorOnTheWorkOfTheSameName(SyncCursorKind kind) {
        targets.updateSyncCursor(7L, kind, "cursor");
        targets.updateRecentWindow(7L, kind, new RecentWindow("resume", AT));
        targets.updateRecentWindow(7L, kind, null);

        var work = MonitoredWork.valueOf(kind.name());
        verify(recorded).recordSyncCursor(7L, work, "cursor");
        verify(recorded).recordRecentWindow(7L, work, "resume", AT);
        verify(recorded).recordRecentWindow(7L, work, null, null);
    }

    @Test
    void shouldStoreIssueAndPullRequestBackfillStateApart() {
        targets.updateIssueBackfillState(7L, 100, 40, AT);
        targets.updatePullRequestBackfillState(7L, 50, null, null);

        verify(recorded).recordBackfillState(7L, MonitoredWork.ISSUE, 100, 40, AT);
        verify(recorded).recordBackfillState(7L, MonitoredWork.PULL_REQUEST, 50, null, null);
    }

    @Test
    void shouldReturnHealthyGitLabSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.findActive(anyLong())).thenReturn(Optional.of(GITLAB));
        when(sources.hasToken(5, IntegrationKind.GITLAB)).thenThrow(unreadable(IntegrationKind.GITLAB));
        when(sources.hasToken(9, IntegrationKind.GITLAB)).thenReturn(true);
        when(sources.hasToken(12, IntegrationKind.GITLAB)).thenReturn(true);

        List<SyncSession> sessions = provider.getSyncSessions(IntegrationKind.GITLAB);

        assertThat(sessions)
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(tuple(9L, "https://gitlab.example.com"), tuple(12L, "https://gitlab.example.com"));
        assertThat(sessions.stream().flatMap(session -> session.syncTargets().stream()))
                .extracting(SyncTarget::id, SyncTarget::scopeId, SyncTarget::authMode)
                .containsExactly(tuple(90L, 9L, AuthMode.ACCESS_TOKEN), tuple(120L, 12L, AuthMode.ACCESS_TOKEN));
    }

    @Test
    void shouldReturnHealthyGitHubSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.findActive(anyLong())).thenReturn(Optional.of(gitHubToken(1L, "https://github.com")));
        when(sources.hasToken(5, IntegrationKind.GITHUB)).thenThrow(unreadable(IntegrationKind.GITHUB));
        when(sources.hasToken(9, IntegrationKind.GITHUB)).thenReturn(true);
        // A GitHub App workspace mints installation tokens and has no stored token to read.
        when(sources.findActive(12)).thenReturn(Optional.of(gitHubApp(1L, 4242L)));

        List<SyncSession> sessions = provider.getSyncSessions(IntegrationKind.GITHUB);

        assertThat(sessions)
                .extracting(SyncSession::scopeId, SyncSession::installationId)
                .containsExactly(tuple(9L, null), tuple(12L, 4242L));
        assertThat(sessions.stream().flatMap(session -> session.syncTargets().stream()))
                .extracting(SyncTarget::id, SyncTarget::scopeId, SyncTarget::authMode, SyncTarget::installationId)
                .containsExactly(
                        tuple(90L, 9L, AuthMode.ACCESS_TOKEN, null),
                        tuple(120L, 12L, AuthMode.INSTALLATION_APP, 4242L));
    }

    @ParameterizedTest
    @CsvSource({"PROVIDER_SUSPENDED, provider_suspended", "CREDENTIAL_REFUSED, credential_revoked"})
    void shouldPauseAGitHubScopeWhenItsConnectionCannotSync(ConnectionProblemType problem, String reason) {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(5), workspace(9)));
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.findActive(5)).thenReturn(Optional.of(gitHubApp(1L, 4242L, problem)));
        when(sources.findActive(9)).thenReturn(Optional.of(gitHubToken(1L, "https://github.com")));
        when(sources.hasToken(9, IntegrationKind.GITHUB)).thenReturn(true);

        assertThat(provider.getSyncSessions(IntegrationKind.GITHUB))
                .extracting(SyncSession::scopeId)
                .containsExactly(9L);
        assertThat(meters.get(MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED)
                        .tags("kind", "github", "reason", reason)
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(provider.getSyncSession(5L, IntegrationKind.GITHUB)).isEmpty();
        assertThat(provider.isScopeActiveForSync(5L)).isFalse();
    }

    @Test
    void shouldReturnNoSyncTargetsWhenWorkspaceHasNoActiveConnection() {
        Workspace unconnected = workspace(7);
        when(workspaceRepository.findById(7L)).thenReturn(Optional.of(unconnected));
        when(repositoryToMonitorRepository.findById(70L)).thenReturn(Optional.of(monitor(unconnected)));

        assertThat(provider.getSyncTargetsForScope(7L)).isEmpty();
        assertThat(provider.findSyncTargetById(70L)).isEmpty();
    }

    /** The organization filter names the workspace's nested group, so its projects are judged by that group. */
    @Test
    void shouldKeepTheProjectsOfAnAllowedNestedGitLabGroup() {
        var filter = syncOnly(Set.of("acme/platform"), List.of());
        provider = new RepositorySyncTargets(scope(filter), sources, mock());
        Workspace nested = workspace(9);
        nested.setAccountLogin("acme/platform");
        RepositoryToMonitor monitor = monitor(nested);
        monitor.setNameWithOwner("acme/platform/api");
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(nested));
        when(repositoryToMonitorRepository.findByWorkspaceId(9L)).thenReturn(List.of(monitor));
        when(sources.findActive(9)).thenReturn(Optional.of(GITLAB));
        when(sources.hasToken(9, IntegrationKind.GITLAB)).thenReturn(true);

        assertThat(provider.getSyncTargetsForScope(9L))
                .extracting(SyncTarget::repositoryNameWithOwner)
                .containsExactly("acme/platform/api");
    }

    @Test
    void shouldLeaveAnEndedSourcesMonitorOutOfTheReplacementSync() {
        var scope = scope(workspaceScopeFilter);
        var workspace = new SyncedWorkspace(9, "workspace-9", "Workspace 9", "org-9", null, true, false);
        when(sources.findActive(9)).thenReturn(Optional.of(gitHubApp(2L, 4242L)));
        assertThat(scope.allowedMonitors(workspace)).isEmpty();
        when(repositoryToMonitorRepository.findById(90L)).thenReturn(Optional.of(monitor(workspace(9))));
        assertThat(provider.findSyncTargetById(90L)).isEmpty();
    }

    /** Two active sources are refused by the database. If they exist, the excluded repository still stays out. */
    @Test
    void shouldKeepAnExcludedGitHubRepositoryOutUnlessTheSourceIsKnownToBeAnotherTool() {
        WorkspaceRepositoryExclusion exclusion = () ->
                Optional.of(new ExcludedRepository(IntegrationKind.GITHUB, "https://github.com", "org-9/repo", null));
        var scope = scope(syncOnly(Set.of(), List.of(exclusion)));
        var workspace = new SyncedWorkspace(9, "workspace-9", "Workspace 9", "org-9", null, true, false);
        when(sources.findActive(9))
                .thenReturn(Optional.of(GITLAB))
                .thenReturn(Optional.of(gitHubToken(1L, "https://github.com")))
                .thenReturn(Optional.empty())
                .thenThrow(new IllegalStateException("two active sources"));

        assertThat(scope.allowedMonitors(workspace)).as("GitLab").hasSize(1);
        assertThat(scope.allowedMonitors(workspace)).as("GitHub").isEmpty();
        assertThat(scope.allowedMonitors(workspace)).as("no source").isEmpty();
        assertThat(scope.allowedMonitors(workspace)).as("two sources").isEmpty();
    }

    @Test
    void shouldReturnOwnSessionWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(workspace(9)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.findActive(9)).thenReturn(Optional.of(GITLAB));
        when(sources.hasToken(9, IntegrationKind.GITLAB)).thenReturn(true);
        lenient().when(sources.hasToken(5, IntegrationKind.GITLAB)).thenThrow(unreadable(IntegrationKind.GITLAB));

        Optional<SyncSession> session = provider.getSyncSession(9L, IntegrationKind.GITLAB);

        assertThat(session)
                .get()
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(9L, "https://gitlab.example.com");
        assertThat(session.orElseThrow().syncTargets())
                .extracting(SyncTarget::id, SyncTarget::authMode)
                .containsExactly(tuple(90L, AuthMode.ACCESS_TOKEN));
        verify(workspaceRepository, never()).findAll();
        verify(sources, never()).hasToken(5, IntegrationKind.GITLAB);
    }

    @Test
    void shouldThrowUnreadableCredentialWhenOwnSessionIsRequested() {
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.findActive(5)).thenReturn(Optional.of(GITLAB));
        when(sources.hasToken(5, IntegrationKind.GITLAB)).thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncSession(5L, IntegrationKind.GITLAB))
                .isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldReturnNoSessionWithoutReadingCredentialsWhenScopeIsNotEligible() {
        Workspace suspended = workspace(2);
        suspended.suspend();
        when(workspaceRepository.findById(1L)).thenReturn(Optional.empty());
        when(workspaceRepository.findById(2L)).thenReturn(Optional.of(suspended));
        when(workspaceRepository.findById(3L)).thenReturn(Optional.of(workspace(3)));
        when(workspaceRepository.findById(4L)).thenReturn(Optional.of(workspace(4)));
        when(sources.findActive(3)).thenReturn(Optional.of(gitHubToken(1L, "https://github.com")));
        when(sources.findActive(4)).thenReturn(Optional.of(GITLAB));
        when(workspaceScopeFilter.isWorkspaceAllowed("org-4")).thenReturn(false);

        assertThat(provider.getSyncSession(1L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(2L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(3L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(4L, IntegrationKind.GITLAB)).isEmpty();
        verify(sources, never()).hasToken(anyLong(), any());
    }

    @Test
    void shouldThrowUnreadableCredentialWhenTargetsOfThatWorkspaceAreRequested() {
        Workspace workspace = workspace(5);
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace));
        when(sources.findActive(5)).thenReturn(Optional.of(GITLAB));
        when(sources.hasToken(5, IntegrationKind.GITLAB)).thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncTargetsForScope(5L)).isInstanceOf(CredentialUnreadableException.class);
    }
}
