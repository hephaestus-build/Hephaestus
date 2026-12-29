package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots.Organizations;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

class WorkspaceOrganizationMembershipAdapterTest extends BaseUnitTest {
    private final Organizations links = mock(Organizations.class);

    private static final ConnectionFencingToken GRANT = new ConnectionFencingToken(7L, IntegrationKind.GITLAB, 0, 0);
    private static final String GROUP = "course/intro";
    private static final long ORGANIZATION_ID = 5L;
    private static final long PROVIDER_ID = 10L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private WorkspaceSyncStates states;

    @Mock
    private ProviderSyncLocks syncLocks;

    @Mock
    private OrganizationMembershipRepository roster;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private TeamMembershipRepository teamMembershipRepository;

    @Mock
    private WorkspaceActorSelector actorSelector;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private ActiveConnections sources;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private UserRepository users;

    @Mock
    private ObjectProvider<PeopleRegistry> people;

    @Mock
    private SyncRunFence fence;

    private WorkspaceOrganizationMembershipAdapter adapter;

    /** The workspaces that a provider sync can still lock, by id. */
    private final Map<Long, Workspace> workspaces = new HashMap<>();

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, links, mock(MembershipService.class));
        lenient().when(providers.providerTypeName(PROVIDER_ID)).thenReturn(IdentityProviderType.GITLAB.name());
        adapter = new WorkspaceOrganizationMembershipAdapter(
                roots,
                states,
                syncLocks,
                roster,
                organizationRepository,
                teamMembershipRepository,
                locks,
                new OrganizationConnections(actorSelector, sources, providers),
                new OtherLinks(providers, users, people),
                fence);
        // The persistence context the container injects; refreshing a workspace the test built changes nothing.
        ReflectionTestUtils.setField(roots, "entityManager", mock(EntityManager.class));
        lenient()
                .when(workspaceRepository.findById(anyLong()))
                .thenAnswer(call -> Optional.ofNullable(workspaces.get(call.<Long>getArgument(0))));
        Organization group = new Organization();
        group.setId(ORGANIZATION_ID);
        group.setLogin(GROUP);
        group.setProviderId(PROVIDER_ID);
        lenient().when(links.workspaceOf(ORGANIZATION_ID)).thenReturn(Optional.empty());
        lenient()
                .when(syncLocks.lockUsers(anyLong(), any()))
                .thenAnswer(call -> Optional.ofNullable(workspaces.get(call.<Long>getArgument(0)))
                        .map(WorkspaceOrganizationMembershipAdapterTest::held));
        when(organizationRepository.findById(ORGANIZATION_ID)).thenReturn(Optional.of(group));
    }

    @Test
    void shouldReachTheOneUnlinkedWorkspaceOnTheGroupsInstanceAmongSamePathWorkspaces() {
        Workspace onOtherInstance = unlinked(1L, PROVIDER_ID + 1);
        Workspace onThisInstance = unlinked(2L, PROVIDER_ID);
        when(workspaceRepository.findAllByAccountLoginIgnoreCase(GROUP))
                .thenReturn(List.of(onOtherInstance, onThisInstance));
        connectedWithSelection(2L, RepositorySelection.ALL);

        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP));

        verify(locks).applyRoster(syncOf(onThisInstance), eq(GRANT), eq(new ProviderMembers.Complete(Map.of())));
        verify(locks, never()).applyRoster(syncOf(onOtherInstance), eq(GRANT), any());
    }

    @Test
    void shouldReachNoWorkspaceWhenTwoUnlinkedWorkspacesOnTheInstanceShareThePath() {
        Workspace first = unlinked(1L, PROVIDER_ID);
        Workspace second = unlinked(2L, PROVIDER_ID);
        when(workspaceRepository.findAllByAccountLoginIgnoreCase(GROUP)).thenReturn(List.of(first, second));

        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP));

        verify(locks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldReachTheLinkedWorkspaceOnlyWhileItIsConnectedToTheGroupsInstance() {
        Workspace linked = linked(3L);
        OrganizationSyncedEvent queued = OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP);

        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(queued);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID + 1));
        adapter.onOrganizationMembershipsSynced(queued);
        verify(locks, never()).applyRoster(any(), any(), any());

        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        connectedWithSelection(3L, RepositorySelection.ALL);
        adapter.onOrganizationMembershipsSynced(queued);
        verify(locks).applyRoster(syncOf(linked), eq(GRANT), eq(new ProviderMembers.Complete(Map.of())));
    }

    @Test
    void shouldGrantNothingFromAGitLabGroupWhoseConnectionIsGoneOrWhichSelectedItsProjects() {
        linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        OrganizationSyncedEvent queued = OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP);

        // No active GitLab connection once the lifecycle lock is held: disconnected or replaced while waiting.
        adapter.onOrganizationMembershipsSynced(queued);
        connectedWithSelection(3L, RepositorySelection.SELECTED);
        adapter.onOrganizationMembershipsSynced(queued);

        verify(locks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldGrantFromAGitHubOrganizationOnlyWhileTheWorkspaceIsConnected() {
        Workspace linked = linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        when(providers.providerTypeName(PROVIDER_ID)).thenReturn(IdentityProviderType.GITHUB.name());
        OrganizationSyncedEvent queued = OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP);

        when(locks.holdActive(3L, IntegrationKind.GITHUB)).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(queued);
        verify(locks, never()).applyRoster(any(), any(), any());

        when(locks.holdActive(3L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(
                        new LockedConnection(new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 0, 0), 0)));
        adapter.onOrganizationMembershipsSynced(queued);
        verify(locks).applyRoster(syncOf(linked), eq(GRANT), eq(new ProviderMembers.Complete(Map.of())));
    }

    @Test
    void shouldOnlyLowerOrEndTheMembershipOfAChangedMemberWhenTheGitHubConnectionIsNotActive() {
        Workspace linked = linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        when(providers.providerTypeName(PROVIDER_ID)).thenReturn(IdentityProviderType.GITHUB.name());
        var active = held(linked);
        when(active.active()).thenReturn(true);
        when(syncLocks.lockUsers(3L, List.of(7L))).thenReturn(Optional.of(active));
        var changed = new MembershipChangedEvent(GRANT, ORGANIZATION_ID, GROUP, 7L, "octocat", null);
        when(locks.holdActive(3L, IntegrationKind.GITHUB)).thenReturn(Optional.empty());
        List<ProviderMembers.Update> applied = new ArrayList<>();
        when(locks.applyRoster(eq(active), eq(GRANT), any())).thenAnswer(call -> {
            applied.add(call.getArgument(2));
            return 1;
        });

        when(teamMembershipRepository.findDistinctUserIdsOfTeams(ORGANIZATION_ID))
                .thenReturn(Set.of(7L));
        adapter.onMemberRemoved(changed);
        when(teamMembershipRepository.findDistinctUserIdsOfTeams(ORGANIZATION_ID))
                .thenReturn(Set.of());
        adapter.onMemberRemoved(changed);

        assertThat(applied)
                .containsExactly(
                        new ProviderMembers.AtMost(7L, ProviderMembers.Role.MEMBER),
                        new ProviderMembers.One(7L, Optional.empty()));
    }

    @Test
    void shouldStopBeforeApplyingTheRosterOfALostRun() {
        linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        when(providers.providerTypeName(PROVIDER_ID)).thenReturn(IdentityProviderType.GITHUB.name());
        when(locks.holdActive(3L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(
                        new LockedConnection(new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 0, 0), 0)));
        doThrow(SyncRunLostException.class).when(fence).check();
        var rosterRead = OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP);

        assertThatThrownBy(() -> adapter.onOrganizationMembershipsSynced(rosterRead))
                .isInstanceOf(SyncRunLostException.class);

        verify(locks, never()).applyRoster(any(), any(), any());
    }

    /** The members that the list omits can still be in the organization, so it only adds. */
    @Test
    void shouldEndNoMembershipWhenTheListOfGitHubMembersIsIncomplete() {
        Workspace linked = linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        when(providers.providerTypeName(PROVIDER_ID)).thenReturn(IdentityProviderType.GITHUB.name());
        when(locks.holdActive(3L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(
                        new LockedConnection(new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 0, 0), 0)));

        when(teamMembershipRepository.findDistinctUserIdsOfTeams(ORGANIZATION_ID))
                .thenReturn(Set.of(7L, 8L));
        adapter.onOrganizationMembershipsSynced(
                new OrganizationSyncedEvent(GRANT, ORGANIZATION_ID, GROUP, false, Set.of(8L)));

        verify(locks)
                .applyRoster(syncOf(linked), eq(GRANT), eq(new ProviderMembers.Incomplete(Set.of(7L, 8L), Set.of(8L))));
        verify(locks, never()).applyRoster(any(), any(), any(ProviderMembers.Complete.class));
    }

    @Test
    void shouldGrantNobodyWhenTheWorkspaceIsGoneWhileTheEventWaits() {
        linked(3L);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        workspaces.remove(3L);

        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(GRANT, ORGANIZATION_ID, GROUP));

        verifyNoInteractions(locks, sources);
    }

    @Test
    void shouldGrantGroupMembersOnlyFromTheConnectedInstanceAndRootAndLeaveOtherProvidersAlone() {
        Workspace linked = new Workspace();
        linked.setId(3L);
        linked.setMembershipConnectionId(GRANT.connectionId());
        workspaces.put(3L, linked);
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID));
        connectedWithSelection(3L, RepositorySelection.ALL);

        assertThat(adapter.mayApplyGroupGrants(held(linked), IdentityProviderType.GITLAB, PROVIDER_ID + 1, GROUP, null))
                .as("teams of another instance")
                .isFalse();
        assertThat(adapter.mayApplyGroupGrants(
                        held(linked), IdentityProviderType.GITLAB, PROVIDER_ID, "course/other", null))
                .as("teams of another root group")
                .isFalse();
        assertThat(adapter.mayApplyGroupGrants(held(linked), IdentityProviderType.GITLAB, PROVIDER_ID, GROUP, null))
                .isTrue();
        when(actorSelector.connectedProviderId(3L)).thenReturn(Optional.of(PROVIDER_ID + 1));
        assertThat(adapter.mayApplyGroupGrants(held(linked), IdentityProviderType.GITLAB, PROVIDER_ID, GROUP, null))
                .as("a workspace now connected to another instance")
                .isFalse();

        Workspace onGitHub = new Workspace();
        onGitHub.setId(4L);
        assertThat(adapter.mayApplyGroupGrants(
                        held(onGitHub), IdentityProviderType.GITHUB, PROVIDER_ID, "octo-org", null))
                .isTrue();
        verify(locks, never()).applyRoster(any(), any(), any());
    }

    private Workspace linked(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setMembershipConnectionId(GRANT.connectionId());
        lenient().when(links.organizationOf(workspace)).thenReturn(Optional.of(ORGANIZATION_ID));
        when(links.workspaceOf(ORGANIZATION_ID)).thenReturn(Optional.of(id));
        workspaces.put(id, workspace);
        return workspace;
    }

    private Workspace unlinked(long id, long connectedProviderId) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin(GROUP);
        when(actorSelector.connectedProviderId(id)).thenReturn(Optional.of(connectedProviderId));
        workspaces.put(id, workspace);
        return workspace;
    }

    private static ProviderSync held(Workspace workspace) {
        var sync = mock(ProviderSync.class);
        lenient().when(sync.workspaceId()).thenReturn(workspace.getId());
        return sync;
    }

    private static ProviderSync syncOf(Workspace workspace) {
        return argThat(sync -> sync != null && sync.workspaceId() == workspace.getId());
    }

    /** The workspace's GitLab connection is active once its lifecycle lock is held, and it stores this selection. */
    private void connectedWithSelection(long workspaceId, RepositorySelection selection) {
        when(locks.holdActive(workspaceId, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(
                        new LockedConnection(new ConnectionFencingToken(7L, IntegrationKind.GITLAB, 0, 0), 0)));
        when(sources.findActive(workspaceId)).thenReturn(Optional.of(gitLab(7L, 42L, "https://gitlab.lrz.de")));
        when(states.followsSelectedOnly(workspaceId, 7L)).thenReturn(selection == RepositorySelection.SELECTED);
    }
}
