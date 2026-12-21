package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceOrganizationLookup;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamMembershipListener.TeamsSyncedEvent;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceTeamMembershipAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long PROVIDER_ID = 10L;
    private static final String ROOT = "course/intro";

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private MembershipService membershipService;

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
                new WorkspaceRootsAdapter(workspaceRepository, membershipService, () -> NewWorkspaceBudget.NOT_SET),
                organizations,
                membershipService,
                syncLocks,
                teamMembershipRepository,
                organizationAdapter);
        Organization group = new Organization();
        group.setId(5L);
        group.setLogin(ROOT);
        group.setProvider(TestEntities.gitProvider(PROVIDER_ID, IdentityProviderType.GITLAB));
        workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.setOrganizationId(group.getId());
        lenient().when(organizations.find(workspace)).thenReturn(Optional.of(group));
        workspace.setMembersSyncedAt(Instant.now());
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        lenient()
                .when(teamMembershipRepository.findDistinctUserIdsOfTeams(any(), anyLong()))
                .thenReturn(Set.of(7L));
        sync = mock(ProviderSync.class);
        lenient().when(sync.workspace()).thenReturn(workspace);
        lenient().when(syncLocks.lockUsers(eq(WORKSPACE_ID), any())).thenReturn(Optional.of(sync));
    }

    @Test
    void shouldAddNobodyFromTeamsTheWorkspaceMayNotTakeMembersFrom() {
        // The group grant authority withholds teams of another instance or root, and of a workspace that selected
        // its projects (WorkspaceOrganizationMembershipAdapterTest).
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(WORKSPACE_ID, ROOT, PROVIDER_ID + 1, true));
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(WORKSPACE_ID, ROOT, PROVIDER_ID + 1, false));
        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(WORKSPACE_ID, "course/other", PROVIDER_ID, false));

        verify(membershipService, never()).ensureMemberships(any(), any());
        verify(organizationAdapter, never()).reconcileWorkspaceMembers(any(), anyLong(), anyBoolean());
    }

    @Test
    void shouldOnlyAddMembersFromAPartialPassOfItsOwnTeams() {
        grantsOwnTeams();

        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(WORKSPACE_ID, ROOT, PROVIDER_ID, false));

        verify(membershipService).ensureMemberships(sync, Set.of(7L));
        verify(organizationAdapter, never()).reconcileWorkspaceMembers(any(), anyLong(), anyBoolean());
    }

    @Test
    void shouldReconcileTheWorkspaceAfterACompletePassOfItsOwnTeams() {
        grantsOwnTeams();

        adapter.onTeamMembershipsSynced(new TeamsSyncedEvent(WORKSPACE_ID, ROOT, PROVIDER_ID, true));

        verify(organizationAdapter).reconcileWorkspaceMembers(sync, 5L, true);
        verify(membershipService, never()).ensureMemberships(any(), any());
    }

    /** The workspace may take members from the teams of its own root group on its connected instance. */
    private void grantsOwnTeams() {
        when(organizationAdapter.mayApplyGroupGrants(sync, IdentityProviderType.GITLAB, PROVIDER_ID, ROOT, null))
                .thenReturn(true);
    }
}
