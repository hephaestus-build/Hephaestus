package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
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
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.work.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/** The sessions and targets that the provider answers, and the state that it stores on a monitor. */
class SyncTargetProviderTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-12-18T10:00:00Z");
    private static final ActiveConnection GITLAB = gitLab(1L, 42L, "https://gitlab.example.com");
    private static final long SYNC_TARGET_ID = 42L;
    private static final long WORKSPACE_ID = 1L;
    private static final long NATIVE_ID = 555L;
    private static final long PROVIDER_ID = 7L;
    private static final String OLD_NAME = "acme/old-widgets";
    private static final String NEW_NAME = "acme/new-widgets";

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private ActiveConnections sources;

    @Mock
    private ConnectionStatus connectionStatus;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private SyncTargetProvider provider;

    @BeforeEach
    void setUp() {
        provider = provider(workspaceScopeFilter);
        ReflectionTestUtils.setField(provider, "entityManager", lockingMonitors());
        lenient()
                .when(workspaceScopeFilter.mayMonitor(anyString(), any(), any(RepositoryToMonitor.class)))
                .thenReturn(true);
        lenient()
                .when(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionId(anyLong(), anyLong()))
                .thenAnswer(call -> List.of(monitor(workspace(call.getArgument(0)), call.getArgument(1))));
    }

    private SyncTargetProvider provider(WorkspaceScopeFilter filter) {
        return new SyncTargetProvider(
                new SyncedWorkspacesAdapter(workspaceRepository, mock()),
                mock(WorkspaceSyncStates.class),
                repositoryToMonitorRepository,
                mock(ResourceReaderRepository.class),
                mock(Removals.class),
                filter,
                sources,
                connectionStatus,
                mock(),
                mock(RepositoryMonitorReplacement.class),
                new RepositoryMonitorEvents(eventPublisher, mock(PrivacyJournal.class)),
                meters,
                mock(),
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
        return monitor(workspace, 1L);
    }

    private static RepositoryToMonitor monitor(Workspace workspace, long connectionId) {
        long id = workspace.getId();
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(id);
        monitor.setId(id * 10 + connectionId - 1);
        monitor.setNameWithOwner("org-" + id + "/repo");
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(connectionId);
        return monitor;
    }

    private void connect(long workspaceId, ActiveConnection source) {
        var active = withAccountPath(source, "org-" + workspaceId);
        lenient().when(sources.activeSources(workspaceId)).thenReturn(List.of(active));
        lenient().when(sources.findActive(workspaceId, active.kind())).thenReturn(Optional.of(active));
        lenient().when(sources.findActive(workspaceId, active.connectionId())).thenReturn(Optional.of(active));
    }

    private static CredentialUnreadableException unreadable(IntegrationKind kind) {
        return new CredentialUnreadableException(50, kind, new IllegalStateException());
    }

    @Test
    void shouldStoreIssueAndPullRequestStateApart() {
        RepositoryToMonitor monitor = monitor(workspace(7));
        when(repositoryToMonitorRepository.findById(70L)).thenReturn(Optional.of(monitor));

        provider.updateBackfillState(70L, SyncCursorKind.ISSUE, 100, 40, AT);
        provider.updateBackfillState(70L, SyncCursorKind.PULL_REQUEST, 50, null, null);
        provider.updateSyncCursor(70L, SyncCursorKind.PULL_REQUEST, "cursor");
        provider.updateRecentWindow(70L, SyncCursorKind.ISSUE, new RecentWindow("resume", AT));

        assertThat(monitor)
                .returns(100, RepositoryToMonitor::getIssueBackfillHighWaterMark)
                .returns(40, RepositoryToMonitor::getIssueBackfillCheckpoint)
                .returns(50, RepositoryToMonitor::getPullRequestBackfillHighWaterMark)
                .returns(null, RepositoryToMonitor::getPullRequestBackfillCheckpoint)
                .returns(AT, RepositoryToMonitor::getBackfillLastRunAt)
                .returns(null, RepositoryToMonitor::getIssueSyncCursor)
                .returns("cursor", RepositoryToMonitor::getPullRequestSyncCursor)
                .returns("resume", RepositoryToMonitor::getIssueRecentCursor)
                .returns(null, RepositoryToMonitor::getPullRequestRecentCursor);
    }

    @Test
    void shouldReturnHealthyGitLabSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        connect(5, GITLAB);
        connect(9, GITLAB);
        connect(12, GITLAB);
        when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);
        when(connectionStatus.hasToken(12, 1L)).thenReturn(true);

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
        connect(5, gitHubToken(1L, "https://github.com"));
        connect(9, gitHubToken(1L, "https://github.com"));
        when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITHUB));
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);
        // A GitHub App workspace mints installation tokens and has no stored token to read.
        connect(12, gitHubApp(1L, 4242L));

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
        connect(5, gitHubApp(1L, 4242L, problem));
        connect(9, gitHubToken(1L, "https://github.com"));
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);

        assertThat(provider.getSyncSessions(IntegrationKind.GITHUB))
                .extracting(SyncSession::scopeId)
                .containsExactly(9L);
        assertThat(meters.get(MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED)
                        .tags("kind", "github", "reason", reason)
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(provider.getSyncSession(5L, IntegrationKind.GITHUB)).isEmpty();
        assertThat(provider.isScopeActiveForSync(5L, IntegrationKind.GITHUB)).isFalse();
    }

    @Test
    void shouldReturnNoSyncTargetsWhenWorkspaceHasNoActiveConnection() {
        Workspace unconnected = workspace(7);
        when(workspaceRepository.findById(7L)).thenReturn(Optional.of(unconnected));
        when(repositoryToMonitorRepository.findById(70L)).thenReturn(Optional.of(monitor(unconnected)));

        assertThat(provider.getSyncTargetsForScope(7L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.findSyncTargetById(70L)).isEmpty();
    }

    /** The organization filter names the workspace's nested group, so its projects are judged by that group. */
    @Test
    void shouldKeepTheProjectsOfAnAllowedNestedGitLabGroup() {
        var filter = syncOnly(Set.of("acme/platform"), List.of());
        provider = provider(filter);
        Workspace nested = workspace(9);
        nested.setAccountLogin("acme/platform");
        RepositoryToMonitor monitor = monitor(nested);
        monitor.setNameWithOwner("acme/platform/api");
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(nested));
        when(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionId(9L, 1L))
                .thenReturn(List.of(monitor));
        var source = withAccountPath(GITLAB, "acme/platform");
        when(sources.findActive(9, IntegrationKind.GITLAB)).thenReturn(Optional.of(source));
        when(sources.findActive(9, 1L)).thenReturn(Optional.of(source));
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);

        assertThat(provider.getSyncTargetsForScope(9L, IntegrationKind.GITLAB))
                .extracting(SyncTarget::repositoryNameWithOwner)
                .containsExactly("acme/platform/api");
    }

    @Test
    void shouldLeaveAnEndedSourcesMonitorOutOfTheReplacementSync() {
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(workspace(9)));
        when(workspaceScopeFilter.isWorkspaceAllowed("org-9")).thenReturn(true);
        connect(9, gitHubApp(2L, 4242L));
        when(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionId(9, 2))
                .thenReturn(List.of());
        assertThat(provider.getSyncTargetsForScope(9L, IntegrationKind.GITHUB)).isEmpty();
        when(repositoryToMonitorRepository.findById(90L)).thenReturn(Optional.of(monitor(workspace(9))));
        assertThat(provider.findSyncTargetById(90L)).isEmpty();
    }

    @Test
    void shouldKeepMatchingNamesAndIdsApartAcrossConnectionsOfTheSameKind() {
        var first = withAccountPath(GITLAB, "one");
        var second = withAccountPath(gitLab(2, 42, "https://other.example.test"), "two");
        var github = withAccountPath(gitHubApp(3, 4242L), "three");
        var ws = workspace(9);
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(ws));
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(ws));
        when(sources.activeSources(9)).thenReturn(List.of(first, github, second));
        when(sources.findActive(9, 1L)).thenReturn(Optional.of(first));
        when(sources.findActive(9, 2L)).thenReturn(Optional.of(second));
        when(sources.findActive(9, 3L)).thenReturn(Optional.of(github));
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);
        when(connectionStatus.hasToken(9, 2L)).thenReturn(true);
        WorkspaceRepositoryExclusion exclusion = () ->
                Optional.of(new ExcludedRepository(IntegrationKind.GITHUB, "https://github.com", "org-9/repo", 9L));
        provider = provider(syncOnly(Set.of(), List.of(exclusion)));

        var sessions = provider.getSyncSessions(IntegrationKind.GITLAB);
        assertThat(sessions)
                .extracting(
                        SyncSession::connectionId,
                        SyncSession::accountLogin,
                        s -> s.syncTargets().getFirst().id())
                .containsExactly(tuple(1L, "one", 90L), tuple(2L, "two", 91L));
        assertThat(provider.getSyncSessions(IntegrationKind.GITHUB))
                .singleElement()
                .satisfies(session -> assertThat(session.syncTargets()).isEmpty());
        assertThat(provider.getSyncSession(9L, IntegrationKind.GITLAB)).isEmpty();
        when(connectionStatus.hasToken(9, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));
        assertThat(provider.getSyncSessions(IntegrationKind.GITLAB))
                .extracting(SyncSession::connectionId)
                .containsExactly(2L);
    }

    @Test
    void shouldDropOnlyTheSessionWhoseConnectionEndedDuringDiscovery() {
        var ended = withAccountPath(gitHubApp(1, 21L), "one");
        var peer = withAccountPath(gitHubApp(2, 22L), "two");
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(9)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        when(sources.activeSources(9)).thenReturn(List.of(ended, peer));
        when(sources.findActive(9, 1L)).thenReturn(Optional.of(ended)).thenReturn(Optional.empty());
        when(sources.findActive(9, 2L)).thenReturn(Optional.of(peer));

        assertThat(provider.getSyncSessions(IntegrationKind.GITHUB))
                .extracting(SyncSession::connectionId)
                .containsExactly(2L);
    }

    @Test
    void shouldSkipAnUnboundSourceWhenAnotherAccountNamesTheWorkspace() {
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(workspace(9)));
        when(sources.findActive(9L, IntegrationKind.GITLAB)).thenReturn(Optional.of(GITLAB));
        provider = provider(syncOnly(Set.of(), List.of()));

        assertThat(provider.getSyncSession(9L, IntegrationKind.GITLAB)).isEmpty();
    }

    @Test
    void shouldReturnOwnSessionWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(workspace(9)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        connect(9, GITLAB);
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);
        lenient().when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));

        Optional<SyncSession> session = provider.getSyncSession(9L, IntegrationKind.GITLAB);

        assertThat(session)
                .get()
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(9L, "https://gitlab.example.com");
        assertThat(session.orElseThrow().syncTargets())
                .extracting(SyncTarget::id, SyncTarget::authMode)
                .containsExactly(tuple(90L, AuthMode.ACCESS_TOKEN));
        verify(workspaceRepository, never()).findAll();
        verify(connectionStatus, never()).hasToken(5, 1L);
    }

    @Test
    void shouldThrowUnreadableCredentialWhenOwnSessionIsRequested() {
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
        when(workspaceScopeFilter.isWorkspaceAllowed(anyString())).thenReturn(true);
        connect(5, GITLAB);
        when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));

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
        connect(3, gitHubToken(1L, "https://github.com"));
        connect(4, GITLAB);
        when(workspaceScopeFilter.isWorkspaceAllowed("org-4")).thenReturn(false);

        assertThat(provider.getSyncSession(1L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(2L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(3L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(4L, IntegrationKind.GITLAB)).isEmpty();
        verify(connectionStatus, never()).hasToken(anyLong(), anyLong());
    }

    @Test
    void shouldThrowUnreadableCredentialWhenTargetsOfThatWorkspaceAreRequested() {
        Workspace workspace = workspace(5);
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace));
        connect(5, GITLAB);
        when(workspaceScopeFilter.isWorkspaceAllowed("org-5")).thenReturn(true);
        when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncTargetsForScope(5L, IntegrationKind.GITLAB))
                .isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldRekeyNameAndRefreshConsumerWhenIdAgreesButNameChanged() {
        RepositoryToMonitor rtm = monitored(NATIVE_ID, OLD_NAME);
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID)).thenReturn(Optional.of(rtm));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, NEW_NAME);

        assertThat(rtm.getNameWithOwner()).isEqualTo(NEW_NAME);
        verify(repositoryToMonitorRepository).saveAndFlush(rtm);
        assertThat(published()).isInstanceOf(MonitoredRepositoriesConfirmedEvent.class);
    }

    /** Every sync comes here for every repository, and a changed event ends the workspace's running answers. */
    @Test
    void shouldNotAnnounceAChangeWhenTheRepositoryIsAsItWas() {
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID))
                .thenReturn(Optional.of(monitored(NATIVE_ID, OLD_NAME)));
        when(repositoryToMonitorRepository.findSourceRepositoryIdsOfMonitor(SYNC_TARGET_ID))
                .thenReturn(List.of(9L));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, OLD_NAME);

        assertThat(published()).isEqualTo(new MonitoredRepositoriesConfirmedEvent(WORKSPACE_ID, 12L, List.of(9L)));
    }

    @Test
    void shouldNotRenameWhenStableIdDisagrees() {
        RepositoryToMonitor rtm = monitored(111L, OLD_NAME);
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID)).thenReturn(Optional.of(rtm));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, 222L, NEW_NAME);

        // A different id means a different repository — never rename by name alone.
        assertThat(rtm.getNameWithOwner()).isEqualTo(OLD_NAME);
        assertThat(rtm.getNativeId()).isEqualTo(111L);
        verify(repositoryToMonitorRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldRekeyEveryMonitorSharingTheRepositoryWhenHealingFromAWebhook() {
        // A repository can be monitored by several tenants at once; a rename webhook names no sync
        // target, so the stable native id is the only handle onto all of them.
        RepositoryToMonitor first = monitored(NATIVE_ID, OLD_NAME);
        first.setId(SYNC_TARGET_ID);
        RepositoryToMonitor second = monitored(NATIVE_ID, OLD_NAME);
        second.setId(SYNC_TARGET_ID + 1);
        when(repositoryToMonitorRepository.findByNativeIdsOnSourceProvider(List.of(NATIVE_ID), PROVIDER_ID))
                .thenReturn(List.of(first, second));
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID)).thenReturn(Optional.of(first));
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID + 1)).thenReturn(Optional.of(second));

        provider.reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, NEW_NAME);

        assertThat(first.getNameWithOwner()).isEqualTo(NEW_NAME);
        assertThat(second.getNameWithOwner()).isEqualTo(NEW_NAME);
    }

    @Test
    void shouldNotRekeyByNameWhenTheWebhookCarriesNoStableId() {
        provider.reconcileSyncTargetsForRepository(PROVIDER_ID, null, NEW_NAME);

        verify(repositoryToMonitorRepository, never()).findByNativeIdsOnSourceProvider(any(), any());
        verify(repositoryToMonitorRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldBeNoOpWhenSyncTargetMissing() {
        when(repositoryToMonitorRepository.findById(SYNC_TARGET_ID)).thenReturn(Optional.empty());

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, NEW_NAME);

        verify(repositoryToMonitorRepository, never()).saveAndFlush(any());
    }

    /** The one event that the provider published. */
    private Object published() {
        var event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        return event.getValue();
    }

    private static RepositoryToMonitor monitored(Long nativeId, String nameWithOwner) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(nativeId);
        monitor.setConnectionId(12L);
        monitor.setNameWithOwner(nameWithOwner);
        monitor.setWorkspaceId(WORKSPACE_ID);
        return monitor;
    }

    /** The provider locks a monitor through the entity manager, which answers with what the repository stub holds. */
    @SuppressWarnings({"DirectInvocationOnMock", "unchecked"}) // The locking query answers from the repository's stubs.
    private EntityManager lockingMonitors() {
        EntityManager entityManager = mock(EntityManager.class);
        TypedQuery<RepositoryToMonitor> locking = mock(TypedQuery.class, RETURNS_SELF);
        AtomicReference<Long> lockedId = new AtomicReference<>();
        lenient()
                .when(entityManager.createQuery(anyString(), eq(RepositoryToMonitor.class)))
                .thenReturn(locking);
        lenient().when(locking.setParameter(eq("id"), any())).thenAnswer(invocation -> {
            lockedId.set(invocation.getArgument(1));
            return locking;
        });
        lenient()
                .when(locking.getResultList())
                .thenAnswer(invocation -> repositoryToMonitorRepository.findById(lockedId.get()).stream()
                        .toList());
        return entityManager;
    }
}
