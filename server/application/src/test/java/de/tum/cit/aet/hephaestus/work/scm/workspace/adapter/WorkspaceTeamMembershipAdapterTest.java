package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceOrganizationLookup;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceTeamMembershipAdapter.TeamsSyncedEvent;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots.Organizations;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceTeamMembershipAdapterTest extends BaseUnitTest {
    private final Organizations links = mock(Organizations.class);

    private static final ConnectionFencingToken GRANT = new ConnectionFencingToken(7L, IntegrationKind.GITLAB, 0, 0);
    private static final long WORKSPACE_ID = 1L;
    private static final long PROVIDER_ID = 10L;
    private static final String ROOT = "course/intro";

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositorySourceLocks locks;

    @Mock
    private ProviderSyncLocks syncLocks;

    @Mock
    private TeamMembershipRepository teamMembershipRepository;

    @Mock
    private WorkspaceOrganizationMembershipAdapter organizationAdapter;

    @Mock
    private WorkspaceOrganizationLookup organizations;

    private WorkspaceTeamMembershipAdapter adapter;
    private Workspace workspace;
    private ProviderSync sync;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceTeamMembershipAdapter(
                new SyncedWorkspacesAdapter(workspaceRepository, links),
                organizations,
                locks,
                syncLocks,
                teamMembershipRepository,
                organizationAdapter);
        Organization group = new Organization();
        group.setId(5L);
        group.setLogin(ROOT);
        group.setProviderId(PROVIDER_ID);
        workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        lenient().when(links.organizationOf(workspace)).thenReturn(Optional.of(group.getId()));
        lenient().when(organizations.find(group.getId())).thenReturn(Optional.of(group));
        workspace.setMembersSyncedAt(Instant.now());
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        lenient()
                .when(teamMembershipRepository.findDistinctUserIdsOfTeams(anyLong()))
                .thenReturn(Set.of(7L));
        sync = mock(ProviderSync.class);
        lenient().when(sync.organizationId()).thenReturn(group.getId());
        lenient().when(sync.hasSyncedMembers()).thenReturn(true);
        lenient().when(syncLocks.lockUsers(eq(WORKSPACE_ID), any())).thenReturn(Optional.of(sync));
    }

    @Test
    void shouldAddNobodyFromTeamsTheWorkspaceMayNotTakeMembersFrom() {
        // The group grant authority withholds teams of another instance or root, and of a workspace that selected
        // its projects (WorkspaceOrganizationMembershipAdapterTest).
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 5L, ROOT, PROVIDER_ID + 1, true));
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 5L, ROOT, PROVIDER_ID + 1, false));
        adapter.onTeamMembershipsSynced(
                new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 5L, "course/other", PROVIDER_ID, false));

        verify(locks, never()).applyRoster(any(), any(), any());
        verify(organizationAdapter, never()).reconcileWorkspaceMembers(any(), any(), anyLong());
    }

    @Test
    void shouldRejectTheTeamsOfAnotherOrganizationEvenWithTheSameRootPath() {
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 6L, ROOT, PROVIDER_ID, false));
        verify(locks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldOnlyAddMembersFromAPartialPassOfItsOwnTeams() {
        grantsOwnTeams();

        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 5L, ROOT, PROVIDER_ID, false));

        verify(locks).applyRoster(sync, GRANT, new ProviderMembers.Incomplete(Set.of(7L), Set.of()));
        verify(organizationAdapter, never()).reconcileWorkspaceMembers(any(), any(), anyLong());
    }

    @Test
    void shouldReconcileTheWorkspaceAfterACompletePassOfItsOwnTeams() {
        grantsOwnTeams();

        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(GRANT, WORKSPACE_ID, 5L, ROOT, PROVIDER_ID, true));

        verify(organizationAdapter).reconcileWorkspaceMembers(sync, GRANT, 5L);
        verify(locks, never()).applyRoster(any(), any(), any());
    }

    /** The workspace may take members from the teams of its own root group on its connected instance. */
    private void grantsOwnTeams() {
        when(organizationAdapter.mayApplyGroupGrants(eq(sync), eq(GRANT), any()))
                .thenReturn(true);
    }
}
