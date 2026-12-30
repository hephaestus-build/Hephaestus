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
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots.Organizations;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

class ScmWorkspaceContentEraserTest extends BaseUnitTest {
    private final Organizations links = mock(Organizations.class);

    private static final long WORKSPACE_ID = 42L;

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
    private WorkspaceMirrorSources sources;

    private ScmWorkspaceContentEraser eraser;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, links, mock());
        var monitors = new WorkspaceRepositoryMonitorsAdapter(
                repositoryToMonitorRepository, new SyncedWorkspacesAdapter(workspaceRepository, links), mock());
        eraser = new ScmWorkspaceContentEraser(
                links,
                roots,
                new WorkspaceQueriesAdapter(workspaceRepository, links, mock(WorkspaceQueryService.class)),
                organizations,
                sources,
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
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        when(repositoryToMonitorRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(monitors);
        when(sources.repositoryIds(WORKSPACE_ID, null))
                .thenReturn(LongStream.rangeClosed(101L, 100L + monitors.size())
                        .boxed()
                        .toList());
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

        InOrder order = inOrder(
                workspaceRepository, unusedRepositories, context, repositoryToMonitorRepository, eventPublisher);
        order.verify(workspaceRepository).findByIdForUpdate(WORKSPACE_ID);
        order.verify(unusedRepositories).lockForRemoval(List.of(101L));
        order.verify(context).exclude(List.of(WORKSPACE_ID));
        order.verify(repositoryToMonitorRepository).flush();
        order.verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, null, List.of(101L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
    }

    @Test
    void erase_releasesTheRepositoryItemsItKeptForStoppedProjectsBeforeTheOrphanCheck() {
        workspaceWithMonitors("acme/alpha");
        when(sources.repositoryIds(WORKSPACE_ID, null)).thenReturn(List.of(101L, 300L));

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(eventPublisher, unusedRepositories);
        order.verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, null, List.of(101L, 300L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
        order.verify(unusedRepositories).deleteIfUnused(300L);
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind#linked")
    void shouldEraseTheMirrorOfEveryCodeHostAndOfNoOtherTool(IntegrationKind kind) {
        assertThat(eraser.covers(kind))
                .isEqualTo(IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind));
    }

    @Test
    void shouldEraseTheMirrorOnlyUnderTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        doThrow(new IllegalStateException("no fence")).when(context).requireExcluded(WORKSPACE_ID);

        assertThatThrownBy(() -> eraser.erase(ref)).hasMessage("no fence");
        verifyNoInteractions(unusedRepositories, eventPublisher);

        doNothing().when(context).requireExcluded(WORKSPACE_ID);
        Workspace workspace = newWorkspace();
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        workspace.setMembershipConnectionId(3L);
        when(links.organizationOf(workspace)).thenReturn(Optional.of(17L));
        var owned = monitorsOf(workspace, "acme/alpha");
        when(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, 7L))
                .thenReturn(owned);
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L));

        eraser.erase(ref);

        verify(links).release(WORKSPACE_ID, 7L);
        verifyNoInteractions(organizations, teamRepository);
        verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, 7L, List.of(101L)));
        verify(repositoryToMonitorRepository).deleteAll(owned);
        verify(unusedRepositories).deleteIfUnused(101L);
    }

    @Test
    void shouldExcludeTeamsOfTheRemainingOrganizationBeforeRemovingSettings() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE_ID, "100", 7L);
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(newWorkspace()));
        when(links.release(WORKSPACE_ID, 7L)).thenReturn(List.of(17L));
        when(organizations.find(17L)).thenReturn(Optional.of(organization(17L, "acme")));
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L));
        when(sources.organizationIds(WORKSPACE_ID)).thenReturn(List.of(18L));
        when(sources.repositoryIds(WORKSPACE_ID, null)).thenReturn(List.of(102L));
        when(teamRepository.findIdsWithoutOrganizationLinkedTo(3L, new Long[] {17L}, new Long[] {101L}))
                .thenReturn(List.of(201L, 202L));
        when(teamRepository.findIdsWithoutOrganizationLinkedTo(3L, new Long[] {18L}, new Long[] {102L}))
                .thenReturn(List.of(202L));

        eraser.erase(ref);

        var order = inOrder(repositoryToMonitorRepository, sources, teamRepository);
        order.verify(repositoryToMonitorRepository).flush();
        order.verify(sources).repositoryIds(WORKSPACE_ID, null);
        order.verify(teamRepository).findAllByIdInAndOrganizationIsNull(List.of(201L));
        order.verify(teamRepository).deleteSettingsOfTeamsWithoutOrganization(WORKSPACE_ID, new Long[] {201L});
    }

    /** Connections takes the context fence between the two steps. */
    @Test
    void shouldWaitForOtherRemovalsBeforeTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L, 300L));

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
        workspace.setMembershipConnectionId(3L);
        when(links.release(WORKSPACE_ID, null)).thenReturn(List.of(7L));
        when(organizations.find(7L)).thenReturn(Optional.of(organization(7L, "acme")));
        when(links.workspaceOf(7L)).thenReturn(Optional.empty());
        Team team = new Team();
        when(teamRepository.findAllByOrganizationIdAndProviderId(7L, 3L)).thenReturn(List.of(team));

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verify(teamRepository).deleteAll(List.of(team));
        verify(organizationMembershipRepository).deleteByOrganizationId(7L);
    }

    @Test
    void erase_releasesTheOrganizationLinkAndFlushesItBeforeTheLastTenantGuardCounts() {
        Workspace workspace = workspaceWithMonitors("acme/alpha");
        workspace.setMembershipConnectionId(3L);
        when(links.release(WORKSPACE_ID, null)).thenReturn(List.of(7L));
        when(organizations.find(7L)).thenReturn(Optional.of(organization(7L, "acme")));
        when(links.workspaceOf(7L)).thenReturn(Optional.empty());

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(links);
        order.verify(links).release(WORKSPACE_ID, null);
        order.verify(links).workspaceOf(7L);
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
