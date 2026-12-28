package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.WorkspaceRepositoryMonitorsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceQueriesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.event.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

class ScmWorkspaceContentEraserTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;
    private static final ActiveConnection CONNECTION =
            ActiveConnectionFixtures.gitLab(7L, 99L, "https://gitlab.example.test");

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Mock
    private WorkspaceSyncStates states;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private UnusedRepositories unusedRepositories;

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private OrganizationMembershipRepository organizationMembershipRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private WorkspaceOrganizationLookup organizations;

    @Mock
    private ConversationContextLocks context;

    @Mock
    private RecordedConnections connections;

    @Mock
    private IdentityProviderLookup identityProviders;

    private ScmWorkspaceContentEraser eraser;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, mock());
        var monitors = new WorkspaceRepositoryMonitorsAdapter(
                repositoryToMonitorRepository, new SyncedWorkspacesAdapter(workspaceRepository));
        eraser = new ScmWorkspaceContentEraser(
                roots,
                roots,
                new WorkspaceQueriesAdapter(
                        workspaceRepository,
                        mock(ReviewScopeRepositoryRepository.class),
                        mock(WorkspaceQueryService.class)),
                organizations,
                new WorkspaceMirrorSources(monitors, repositoryRepository, connections, identityProviders),
                monitors,
                repositoryRepository,
                unusedRepositories,
                teamRepository,
                new OrganizationMirrorEraser(teamRepository, organizationMembershipRepository, states),
                eventPublisher,
                context);
    }

    /** A workspace with an active connection whose monitors read the repositories 101, 102 and so on. */
    private Workspace workspaceWithMonitors(String... namesWithOwner) {
        Workspace workspace = newWorkspace();
        connectedWith(workspace, monitorsOf(workspace, namesWithOwner));
        return workspace;
    }

    private void connectedWith(Workspace workspace, List<RepositoryToMonitor> monitors) {
        when(connections.findAll(WORKSPACE_ID))
                .thenReturn(List.of(ActiveConnectionFixtures.recorded(CONNECTION, ConnectionState.ACTIVE)));
        store(workspace, monitors);
    }

    private static List<RepositoryToMonitor> monitorsOf(Workspace workspace, String... namesWithOwner) {
        return LongStream.rangeClosed(1L, namesWithOwner.length)
                .mapToObj(nativeId -> {
                    RepositoryToMonitor monitor = new RepositoryToMonitor();
                    monitor.setNativeId(nativeId);
                    monitor.setNameWithOwner(namesWithOwner[(int) nativeId - 1]);
                    monitor.setWorkspaceId(workspace.getId());
                    return monitor;
                })
                .toList();
    }

    private void store(Workspace workspace, List<RepositoryToMonitor> monitors) {
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        mirror(monitors);
    }

    private void mirror(List<RepositoryToMonitor> monitors) {
        when(repositoryToMonitorRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(monitors);
        when(identityProviders.findId(IdentityProviderType.GITLAB, CONNECTION.serverUrl()))
                .thenReturn(Optional.of(3L));
        when(repositoryRepository.findIdsByProvider(
                        3L,
                        monitors.stream().map(RepositoryToMonitor::getNativeId).collect(Collectors.toSet())))
                .thenReturn(LongStream.rangeClosed(101L, 100L + monitors.size())
                        .boxed()
                        .toList());
    }

    private void endConnection() {
        when(connections.find(WORKSPACE_ID, CONNECTION.connectionId()))
                .thenReturn(Optional.of(ActiveConnectionFixtures.recorded(CONNECTION, ConnectionState.DISCONNECTED)));
    }

    @Test
    void erase_delegatesTheCascadeToTheOrphanGuardedDeleteForEveryMonitoredRepository() {
        workspaceWithMonitors("acme/alpha", "acme/beta");

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verify(unusedRepositories).deleteIfUnused(101L);
        verify(unusedRepositories).deleteIfUnused(102L);
    }

    @Test
    void erase_clearsThisWorkspacesMonitorsAndFlushesBeforeTheOrphanCheckReadsThem() {
        Workspace workspace = newWorkspace();
        var monitors = monitorsOf(workspace, "acme/alpha");
        connectedWith(workspace, monitors);
        // countForRepository is a native query that does not see a deletion that waits for the flush.
        var stored = new ArrayList<>(monitors);
        var waiting = new ArrayList<RepositoryToMonitor>();
        var readByTheCheck = new ArrayList<List<RepositoryToMonitor>>();
        doAnswer(call -> waiting.addAll(monitors))
                .when(repositoryToMonitorRepository)
                .deleteAll(monitors);
        doAnswer(call -> stored.removeAll(waiting))
                .when(repositoryToMonitorRepository)
                .flush();
        doAnswer(call -> readByTheCheck.add(List.copyOf(stored)))
                .when(unusedRepositories)
                .deleteIfUnused(101L);

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        assertThat(readByTheCheck).containsExactly(List.of());
    }

    /**
     * The event's listeners run in no fixed order: each finds the context fence held. An eraser that waits for another
     * removal holds no fence yet.
     */
    @Test
    void erase_publishesTheDerivedRowEventBeforeDroppingTheItemsItPointsAt() {
        workspaceWithMonitors("acme/alpha");

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(workspaceRepository, unusedRepositories, context, eventPublisher);
        order.verify(workspaceRepository).findByIdForUpdate(WORKSPACE_ID);
        order.verify(unusedRepositories).lockForRemoval(List.of(101L));
        order.verify(context).exclude(List.of(WORKSPACE_ID));
        order.verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID));
        order.verify(eventPublisher).publishEvent(new RepositoryMonitoringChangedEvent(WORKSPACE_ID, List.of(101L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
    }

    @Test
    void erase_releasesTheRepositoryItemsItKeptForStoppedProjectsBeforeTheOrphanCheck() {
        workspaceWithMonitors("acme/alpha");
        when(repositoryRepository.findIndexedRepositoryIds(WORKSPACE_ID)).thenReturn(List.of(101L, 300L));

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(eventPublisher, unusedRepositories);
        order.verify(eventPublisher)
                .publishEvent(new RepositoryMonitoringChangedEvent(WORKSPACE_ID, List.of(101L, 300L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
        order.verify(unusedRepositories).deleteIfUnused(300L);
    }

    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldEraseTheMirrorOfEveryCodeHostAndOfNoOtherTool(IntegrationKind kind) {
        assertThat(eraser.covers(kind)).isEqualTo(kind == IntegrationKind.GITHUB || kind == IntegrationKind.GITLAB);
    }

    @Test
    void shouldEraseTheMirrorOnlyUnderTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        doThrow(new IllegalStateException("no fence")).when(context).requireExcluded(WORKSPACE_ID);

        assertThatThrownBy(() -> eraser.erase(ref)).hasMessage("no fence");
        verifyNoInteractions(unusedRepositories, eventPublisher);

        doNothing().when(context).requireExcluded(WORKSPACE_ID);
        endConnection();
        Workspace workspace = newWorkspace();
        store(workspace, monitorsOf(workspace, "acme/alpha"));
        eraser.erase(ref);
        verify(unusedRepositories).deleteIfUnused(101L);
    }

    /** Connections takes the context fence between the two steps. */
    @Test
    void shouldWaitForOtherRemovalsBeforeTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        endConnection();
        var monitor = new RepositoryToMonitor();
        monitor.setNativeId(1L);
        mirror(List.of(monitor));
        when(repositoryRepository.findIndexedRepositoryIds(WORKSPACE_ID)).thenReturn(List.of(300L));

        eraser.hold(ref);

        verify(unusedRepositories).lockForRemoval(List.of(101L, 300L));
        verifyNoInteractions(context, eventPublisher);
    }

    @Test
    void erase_onMissingWorkspace_isASilentNoOp() {
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.empty());

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verifyNoInteractions(eventPublisher, unusedRepositories, teamRepository);
    }

    @Test
    void erase_dropsOrgTierMirrorOnlyWhenThisIsTheLastWorkspaceForTheOrganization() {
        Workspace workspace = workspaceWithMonitors("acme/alpha");
        workspace.setOrganizationId(7L);
        when(organizations.find(workspace.getOrganizationId())).thenReturn(Optional.of(organization(7L, "acme")));
        when(workspaceRepository.countOtherActiveWorkspacesForOrganization(7L, WORKSPACE_ID))
                .thenReturn(0L);
        Team team = new Team();
        when(teamRepository.findAllByOrganizationIdAndProviderId(7L, 3L)).thenReturn(List.of(team));

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verify(teamRepository).deleteAll(List.of(team));
        verify(organizationMembershipRepository).deleteByOrganizationId(7L);
    }

    @Test
    void erase_releasesTheOrganizationLinkAndFlushesItBeforeTheLastTenantGuardCounts() {
        Workspace workspace = workspaceWithMonitors("acme/alpha");
        workspace.setOrganizationId(7L);
        when(organizations.find(workspace.getOrganizationId())).thenReturn(Optional.of(organization(7L, "acme")));
        when(workspaceRepository.countOtherActiveWorkspacesForOrganization(7L, WORKSPACE_ID))
                .thenReturn(0L);

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        // A retained organization link would occupy its unique binding slot after disconnect.
        assertThat(workspace.getOrganizationId()).isNull();
        // Flushed first, or the guard's COUNT still reads the stale link.
        InOrder order = inOrder(workspaceRepository);
        order.verify(workspaceRepository).saveAndFlush(workspace);
        order.verify(workspaceRepository).countOtherActiveWorkspacesForOrganization(7L, WORKSPACE_ID);
    }

    private static Workspace newWorkspace() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        return workspace;
    }

    private static Organization organization(long id, String login) {
        Organization organization = new Organization();
        organization.setId(id);
        organization.setLogin(login);
        IdentityProvider provider = new IdentityProvider();
        provider.setId(3L);
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        return organization;
    }
}
