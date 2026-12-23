package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.ResourceReaderRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/** The sync targets that the Work-side provider builds over the Workspaces sync scope, as one unit. */
class WorkspaceSyncTargetProviderEnumerationTest extends BaseUnitTest {

    private static final SourceConnection GITLAB = gitLab(1L, 42L, "https://gitlab.example.com");

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private SourceConnections sources;

    @Mock
    private SourceCredentials credentials;

    @Mock
    private WorkspaceSourceConnection sourceConnection;

    private RepositorySyncTargets provider;

    @BeforeEach
    void setUp() {
        provider = new RepositorySyncTargets(scope(workspaceScopeFilter), sources, credentials);
        lenient()
                .when(workspaceScopeFilter.mayMonitor(any(Workspace.class), any(), any(RepositoryToMonitor.class)))
                .thenReturn(true);
    }

    private WorkspaceSyncTargetProvider scope(WorkspaceScopeFilter filter) {
        return new WorkspaceSyncTargetProvider(
                workspaceRepository,
                repositoryToMonitorRepository,
                mock(ResourceReaderRepository.class),
                mock(PersonDataWriteFence.class),
                filter,
                sourceConnection,
                mock(ReviewScopeRepositoryRepository.class),
                mock(ApplicationEventPublisher.class),
                new SimpleMeterRegistry(),
                mock(PrivacyJournal.class),
                mock(RepositoryObservationStore.class));
    }

    private static SyncSchedulerProperties syncOnly(Set<String> organizations) {
        return new SyncSchedulerProperties(
                true,
                7,
                "0 0 3 * * *",
                15,
                null,
                new SyncSchedulerProperties.FilterProperties(organizations, Set.of()));
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug("workspace-" + id);
        workspace.setDisplayName("Workspace " + id);
        workspace.setAccountLogin("org-" + id);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(id);
        monitor.setId(id * 10);
        monitor.setNameWithOwner("org-" + id + "/repo");
        monitor.setWorkspace(workspace);
        workspace.getRepositoriesToMonitor().add(monitor);
        return workspace;
    }

    private static CredentialUnreadableException unreadable(IntegrationKind kind) {
        return new CredentialUnreadableException(50, kind, new IllegalStateException());
    }

    @Test
    void shouldReturnHealthyGitLabSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        when(sourceConnection.activeKind(anyLong())).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(sources.findActive(anyLong())).thenReturn(Optional.of(GITLAB));
        when(credentials.findActiveBearerToken(5, IntegrationKind.GITLAB))
                .thenThrow(unreadable(IntegrationKind.GITLAB));
        when(credentials.findActiveBearerToken(9, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-nine", null)));
        when(credentials.findActiveBearerToken(12, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-twelve", null)));

        List<SyncSession> sessions = provider.getSyncSessions(IntegrationKind.GITLAB);

        assertThat(sessions)
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(tuple(9L, "https://gitlab.example.com"), tuple(12L, "https://gitlab.example.com"));
        assertThat(sessions.stream().flatMap(session -> session.syncTargets().stream()))
                .extracting(SyncTarget::id, SyncTarget::scopeId, SyncTarget::accessToken, SyncTarget::authMode)
                .containsExactly(
                        tuple(90L, 9L, "glpat-nine", AuthMode.ACCESS_TOKEN),
                        tuple(120L, 12L, "glpat-twelve", AuthMode.ACCESS_TOKEN));
    }

    @Test
    void shouldReturnHealthyGitHubSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        when(sourceConnection.activeKind(anyLong())).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(sources.findActive(anyLong())).thenReturn(Optional.of(gitHubToken(1L, "https://github.com")));
        when(credentials.findActiveBearerToken(5, IntegrationKind.GITHUB))
                .thenThrow(unreadable(IntegrationKind.GITHUB));
        when(credentials.findActiveBearerToken(9, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new BearerToken("ghp-nine", null)));
        // A GitHub App workspace mints installation tokens and has no stored token to read.
        when(sources.findActive(12)).thenReturn(Optional.of(gitHubApp(2L, 4242L)));

        List<SyncSession> sessions = provider.getSyncSessions(IntegrationKind.GITHUB);

        assertThat(sessions)
                .extracting(SyncSession::scopeId, SyncSession::installationId)
                .containsExactly(tuple(9L, null), tuple(12L, 4242L));
        assertThat(sessions.stream().flatMap(session -> session.syncTargets().stream()))
                .extracting(
                        SyncTarget::id,
                        SyncTarget::scopeId,
                        SyncTarget::accessToken,
                        SyncTarget::authMode,
                        SyncTarget::installationId)
                .containsExactly(
                        tuple(90L, 9L, "ghp-nine", AuthMode.ACCESS_TOKEN, null),
                        tuple(120L, 12L, null, AuthMode.INSTALLATION_APP, 4242L));
    }

    @Test
    void shouldPauseAGitHubScopeWhoseCredentialWasRefused() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(5), workspace(9)));
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        when(sourceConnection.activeKind(anyLong())).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(sources.findActive(anyLong())).thenReturn(Optional.of(gitHubToken(1L, "https://github.com")));
        when(credentials.findActiveBearerToken(9, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new BearerToken("ghp-nine", null)));
        when(sourceConnection.credentialRefused(5L)).thenReturn(true);

        assertThat(provider.getSyncSessions(IntegrationKind.GITHUB))
                .extracting(SyncSession::scopeId)
                .containsExactly(9L);
        assertThat(provider.getSyncSession(5L, IntegrationKind.GITHUB)).isEmpty();
        assertThat(provider.isScopeActiveForSync(5L)).isFalse();
    }

    @Test
    void shouldReturnNoSyncTargetsWhenWorkspaceHasNoActiveConnection() {
        Workspace unconnected = workspace(7);
        when(workspaceRepository.findById(7L)).thenReturn(Optional.of(unconnected));
        when(repositoryToMonitorRepository.findById(70L))
                .thenReturn(unconnected.getRepositoriesToMonitor().stream().findFirst());

        assertThat(provider.getSyncTargetsForScope(7L)).isEmpty();
        assertThat(provider.findSyncTargetById(70L)).isEmpty();
    }

    /** The organization filter names the workspace's nested group, so its projects are judged by that group. */
    @Test
    void shouldKeepTheProjectsOfAnAllowedNestedGitLabGroup() {
        var filter = new WorkspaceScopeFilter(syncOnly(Set.of("acme/platform")), List.of());
        provider = new RepositorySyncTargets(scope(filter), sources, credentials);
        Workspace nested = workspace(9);
        nested.setAccountLogin("acme/platform");
        RepositoryToMonitor monitor =
                nested.getRepositoriesToMonitor().iterator().next();
        monitor.setNameWithOwner("acme/platform/api");
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(nested));
        when(repositoryToMonitorRepository.findByWorkspaceId(9L)).thenReturn(List.of(monitor));
        when(sourceConnection.activeKind(9)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(sources.findActive(9)).thenReturn(Optional.of(GITLAB));
        when(credentials.findActiveBearerToken(9, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-nine", null)));

        assertThat(provider.getSyncTargetsForScope(9L))
                .extracting(SyncTarget::repositoryNameWithOwner)
                .containsExactly("acme/platform/api");
    }

    /** Two active sources are refused by the database. If they exist, the excluded repository still stays out. */
    @Test
    void shouldKeepAnExcludedGitHubRepositoryOutUnlessTheSourceIsKnownToBeAnotherTool() {
        WorkspaceRepositoryExclusion exclusion = () ->
                Optional.of(new ExcludedRepository(IntegrationKind.GITHUB, "https://github.com", "org-9/repo", null));
        var scope = scope(new WorkspaceScopeFilter(syncOnly(Set.of()), List.of(exclusion)));
        Workspace workspace = workspace(9);
        when(sourceConnection.activeKind(9))
                .thenReturn(Optional.of(IntegrationKind.GITLAB))
                .thenReturn(Optional.of(IntegrationKind.GITHUB))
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
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        when(sourceConnection.activeKind(9)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(sources.findActive(9)).thenReturn(Optional.of(GITLAB));
        when(credentials.findActiveBearerToken(9, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-nine", null)));
        lenient()
                .when(credentials.findActiveBearerToken(5, IntegrationKind.GITLAB))
                .thenThrow(unreadable(IntegrationKind.GITLAB));

        Optional<SyncSession> session = provider.getSyncSession(9L, IntegrationKind.GITLAB);

        assertThat(session)
                .get()
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(9L, "https://gitlab.example.com");
        assertThat(session.orElseThrow().syncTargets())
                .extracting(SyncTarget::id, SyncTarget::accessToken, SyncTarget::authMode)
                .containsExactly(tuple(90L, "glpat-nine", AuthMode.ACCESS_TOKEN));
        verify(workspaceRepository, never()).findAll();
        verify(credentials, never()).findActiveBearerToken(5, IntegrationKind.GITLAB);
    }

    @Test
    void shouldThrowUnreadableCredentialWhenOwnSessionIsRequested() {
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        when(sourceConnection.activeKind(5)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(sources.findActive(5)).thenReturn(Optional.of(GITLAB));
        when(credentials.findActiveBearerToken(5, IntegrationKind.GITLAB))
                .thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncSession(5L, IntegrationKind.GITLAB))
                .isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldReturnNoSessionWithoutReadingCredentialsWhenScopeIsNotEligible() {
        Workspace suspended = workspace(2);
        suspended.suspend();
        Workspace filtered = workspace(4);
        when(workspaceRepository.findById(1L)).thenReturn(Optional.empty());
        when(workspaceRepository.findById(2L)).thenReturn(Optional.of(suspended));
        when(workspaceRepository.findById(3L)).thenReturn(Optional.of(workspace(3)));
        when(workspaceRepository.findById(4L)).thenReturn(Optional.of(filtered));
        when(sourceConnection.activeKind(3)).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(sourceConnection.activeKind(4)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(workspaceScopeFilter.isWorkspaceAllowed(filtered)).thenReturn(false);

        assertThat(provider.getSyncSession(1L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(2L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(3L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(4L, IntegrationKind.GITLAB)).isEmpty();
        verify(credentials, never()).findActiveBearerToken(anyLong(), any());
    }

    @Test
    void shouldThrowUnreadableCredentialWhenTargetsOfThatWorkspaceAreRequested() {
        Workspace workspace = workspace(5);
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace));
        when(repositoryToMonitorRepository.findByWorkspaceId(5L))
                .thenReturn(List.copyOf(workspace.getRepositoriesToMonitor()));
        when(sourceConnection.activeKind(5)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(sources.findActive(5)).thenReturn(Optional.of(GITLAB));
        when(credentials.findActiveBearerToken(5, IntegrationKind.GITLAB))
                .thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncTargetsForScope(5L)).isInstanceOf(CredentialUnreadableException.class);
    }
}
