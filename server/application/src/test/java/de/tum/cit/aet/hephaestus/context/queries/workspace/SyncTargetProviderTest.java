package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder.syncTarget;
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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolSyncTargets;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.context.queries.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/** The sessions and targets that the provider answers from the rows of the tools, and what it asks a tool to store. */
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
    private ToolSyncTargets otherTool;

    @Mock
    private ToolSyncTargets tool;

    @Mock
    private RepositoryMonitors monitors;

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
        lenient()
                .when(workspaceScopeFilter.mayMonitor(any(), anyString(), anyLong()))
                .thenReturn(true);
        lenient()
                .when(tool.ofConnection(anyLong(), anyLong()))
                .thenAnswer(call -> List.of(target(call.getArgument(0), call.getArgument(1))));
    }

    private SyncTargetProvider provider(WorkspaceScopeFilter filter) {
        return new SyncTargetProvider(
                new SyncedWorkspacesAdapter(workspaceRepository, mock()),
                mock(WorkspaceSyncStates.class),
                List.of(otherTool, tool),
                monitors,
                mock(Removals.class),
                filter,
                sources,
                connectionStatus,
                mock(),
                new RepositoryMonitorEvents(eventPublisher, mock(PrivacyJournal.class)),
                meters,
                mock());
    }

    private static WorkspaceScopeFilter syncOnly(
            Set<String> repositories, List<WorkspaceRepositoryExclusion> exclusions) {
        var properties = new SyncSchedulerProperties(
                7, "0 0 3 * * *", 15, null, new SyncSchedulerProperties.FilterProperties(repositories));
        return new WorkspaceScopeFilter(properties, exclusions);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug("workspace-" + id);
        workspace.setDisplayName("Workspace " + id);
        workspace.setAccountLogin("org-" + id);
        return workspace;
    }

    /** The only repository that the workspace follows through this connection. */
    private static SyncTarget target(long workspaceId, long connectionId) {
        return syncTarget()
                .id(workspaceId * 10 + connectionId - 1)
                .scopeId(workspaceId)
                .connectionId(connectionId)
                .nativeId(workspaceId)
                .repositoryNameWithOwner("org-" + workspaceId + "/repo")
                .build();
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
    void shouldStoreOnlyInTheToolThatHasTheRow() {
        when(tool.find(70L)).thenReturn(Optional.of(target(7, 1)));

        provider.updateSyncTimestamp(70L, SyncType.ISSUES, AT);
        provider.updateSyncTimestamp(71L, SyncType.ISSUES, AT);

        verify(tool).recordRead(70L, SyncType.ISSUES, AT);
        verify(tool, never()).recordRead(71L, SyncType.ISSUES, AT);
        verify(otherTool, never()).recordRead(anyLong(), any(), any());
    }

    @Test
    void shouldReturnHealthyGitLabSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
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
                .extracting(SyncTarget::id, SyncTarget::scopeId)
                .containsExactly(tuple(90L, 9L), tuple(120L, 12L));
    }

    @Test
    void shouldReturnHealthyGitHubSessionsWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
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
                .extracting(SyncTarget::id, SyncTarget::scopeId)
                .containsExactly(tuple(90L, 9L), tuple(120L, 12L));
    }

    @ParameterizedTest
    @CsvSource({"PROVIDER_SUSPENDED, provider_suspended", "CREDENTIAL_REFUSED, credential_revoked"})
    void shouldPauseAGitHubScopeWhenItsConnectionCannotSync(ConnectionProblemType problem, String reason) {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(5), workspace(9)));
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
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
        when(tool.find(70L)).thenReturn(Optional.of(target(7, 1)));

        assertThat(provider.getSyncTargetsForScope(7L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.findSyncTargetById(70L)).isEmpty();
    }

    @Test
    void shouldKeepTheProjectsOfAnAllowedNestedGitLabGroup() {
        var filter = syncOnly(Set.of("acme/platform/api"), List.of());
        provider = provider(filter);
        Workspace nested = workspace(9);
        nested.setAccountLogin("acme/platform");
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(nested));
        when(tool.ofConnection(9L, 1L))
                .thenReturn(List.of(syncTarget()
                        .scopeId(9L)
                        .repositoryNameWithOwner("acme/platform/api")
                        .build()));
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
        connect(9, gitHubApp(2L, 4242L));
        when(tool.ofConnection(9, 2)).thenReturn(List.of());
        assertThat(provider.getSyncTargetsForScope(9L, IntegrationKind.GITHUB)).isEmpty();
        when(tool.find(90L)).thenReturn(Optional.of(target(9, 1)));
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
        connect(9, GITLAB);
        when(connectionStatus.hasToken(9, 1L)).thenReturn(true);
        lenient().when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));

        Optional<SyncSession> session = provider.getSyncSession(9L, IntegrationKind.GITLAB);

        assertThat(session)
                .get()
                .extracting(SyncSession::scopeId, SyncSession::serverUrl)
                .containsExactly(9L, "https://gitlab.example.com");
        assertThat(session.orElseThrow().syncTargets())
                .extracting(SyncTarget::id)
                .containsExactly(90L);
        verify(workspaceRepository, never()).findAll();
        verify(connectionStatus, never()).hasToken(5, 1L);
    }

    @Test
    void shouldThrowUnreadableCredentialWhenOwnSessionIsRequested() {
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace(5)));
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
        connect(3, gitHubToken(1L, "https://github.com"));

        assertThat(provider.getSyncSession(1L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(2L, IntegrationKind.GITLAB)).isEmpty();
        assertThat(provider.getSyncSession(3L, IntegrationKind.GITLAB)).isEmpty();
        verify(connectionStatus, never()).hasToken(anyLong(), anyLong());
    }

    @Test
    void shouldThrowUnreadableCredentialWhenTargetsOfThatWorkspaceAreRequested() {
        Workspace workspace = workspace(5);
        when(workspaceRepository.findById(5L)).thenReturn(Optional.of(workspace));
        connect(5, GITLAB);
        when(connectionStatus.hasToken(5, 1L)).thenThrow(unreadable(IntegrationKind.GITLAB));

        assertThatThrownBy(() -> provider.getSyncTargetsForScope(5L, IntegrationKind.GITLAB))
                .isInstanceOf(CredentialUnreadableException.class);
    }

    @Test
    void shouldRekeyNameAndRefreshConsumerWhenIdAgreesButNameChanged() {
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(monitored(SYNC_TARGET_ID)));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, NEW_NAME);

        verify(monitors).rename(WORKSPACE_ID, SYNC_TARGET_ID, NEW_NAME);
        assertThat(published()).isInstanceOf(MonitoredRepositoriesConfirmedEvent.class);
    }

    @Test
    void shouldKeepTheNameWhileAnotherMonitorOfTheConnectionHoldsTheNewOne() {
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(monitored(SYNC_TARGET_ID)));
        when(monitors.findAt(WORKSPACE_ID, 12L, NEW_NAME))
                .thenReturn(Optional.of(new RepositoryMonitor(
                        99L, WORKSPACE_ID, 12L, 999L, NEW_NAME, List.of(), null, null, null, false, false)));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, NEW_NAME);

        verify(monitors, never()).rename(anyLong(), anyLong(), anyString());
    }

    /** Every sync comes here for every repository, and a changed event ends the workspace's running answers. */
    @Test
    void shouldNotAnnounceAChangeWhenTheRepositoryIsAsItWas() {
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(monitored(SYNC_TARGET_ID)));
        when(monitors.repositoryIds(SYNC_TARGET_ID)).thenReturn(List.of(9L));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, OLD_NAME);

        assertThat(published()).isEqualTo(new MonitoredRepositoriesConfirmedEvent(WORKSPACE_ID, 12L, List.of(9L)));
    }

    /** A different id means a different repository. */
    @Test
    void shouldNotRenameWhenStableIdDisagrees() {
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(monitored(SYNC_TARGET_ID)));

        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID + 1, NEW_NAME);

        verify(monitors, never()).rename(anyLong(), anyLong(), anyString());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void aDeliveryConfirmsOnlyItsOwnMonitorEvenWhenOtherConnectionsShareTheRepository() {
        var own = monitored(SYNC_TARGET_ID);
        var otherWorkspace = syncTarget()
                .id(SYNC_TARGET_ID + 1)
                .scopeId(WORKSPACE_ID + 1)
                .connectionId(13L)
                .nativeId(NATIVE_ID)
                .repositoryNameWithOwner(OLD_NAME)
                .build();
        var otherConnection = syncTarget()
                .id(SYNC_TARGET_ID + 2)
                .scopeId(WORKSPACE_ID)
                .connectionId(14L)
                .nativeId(NATIVE_ID)
                .repositoryNameWithOwner(OLD_NAME)
                .build();
        when(tool.ofRepository(PROVIDER_ID, NATIVE_ID)).thenReturn(List.of(own, otherWorkspace, otherConnection));
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(own));

        WorkReadTarget.withConnection(WORKSPACE_ID, 12L, () -> {
            provider.reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, NEW_NAME);
            return null;
        });

        verify(monitors).rename(WORKSPACE_ID, SYNC_TARGET_ID, NEW_NAME);
        verify(tool, never()).lock(otherWorkspace.id());
        verify(tool, never()).lock(otherConnection.id());
    }

    @Test
    void anUnboundReconciliationUpdatesEveryMonitorSharingTheRepository() {
        var first = monitored(SYNC_TARGET_ID);
        var second = monitored(SYNC_TARGET_ID + 1);
        when(tool.ofRepository(PROVIDER_ID, NATIVE_ID)).thenReturn(List.of(first, second));
        when(tool.lock(SYNC_TARGET_ID)).thenReturn(Optional.of(first));
        when(tool.lock(SYNC_TARGET_ID + 1)).thenReturn(Optional.of(second));

        provider.reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, NEW_NAME);

        verify(monitors).rename(WORKSPACE_ID, SYNC_TARGET_ID, NEW_NAME);
        verify(monitors).rename(WORKSPACE_ID, SYNC_TARGET_ID + 1, NEW_NAME);
    }

    @Test
    void shouldNotRekeyByNameWhenTheWebhookCarriesNoStableId() {
        provider.reconcileSyncTargetsForRepository(PROVIDER_ID, null, NEW_NAME);

        verify(tool, never()).ofRepository(anyLong(), anyLong());
        verify(monitors, never()).rename(anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldBeNoOpWhenSyncTargetMissing() {
        provider.reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, NEW_NAME);

        verify(monitors, never()).rename(anyLong(), anyLong(), anyString());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    /** The one event that the provider published. */
    private Object published() {
        var event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        return event.getValue();
    }

    private static SyncTarget monitored(long id) {
        return syncTarget()
                .id(id)
                .scopeId(WORKSPACE_ID)
                .connectionId(12L)
                .nativeId(NATIVE_ID)
                .repositoryNameWithOwner(OLD_NAME)
                .build();
    }
}
