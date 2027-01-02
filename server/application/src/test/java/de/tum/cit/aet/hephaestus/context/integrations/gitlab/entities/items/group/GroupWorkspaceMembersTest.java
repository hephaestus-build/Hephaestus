package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter.OtherLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRosterQueries.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers.Role;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GroupWorkspaceMembersTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long PROVIDER = 10L;
    private static final long PERSON = 7L;

    private final ActiveConnection connection = ActiveConnectionFixtures.gitLab(3L, 500L, "https://gitlab.example");
    private final ConnectionFencingToken grant = connection.fencingToken();
    private final Group root = new Group();

    @Mock
    private GroupRosterQueries rosters;

    @Mock
    private WorkspaceGroupRepository workspaceGroups;

    @Mock
    private ProjectMemberRepository projectMembers;

    @Mock
    private WorkspaceLookup workspaces;

    @Mock
    private WorkspaceSyncStates states;

    @Mock
    private ProviderSyncLocks syncLocks;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private RepositorySourceLocks sourceLocks;

    @Mock
    private ActiveConnections connections;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private OtherLinks otherLinks;

    @Mock
    private SyncRunFence fence;

    @Mock
    private ProviderSync sync;

    private GroupWorkspaceMembers members;

    @BeforeEach
    void setUp() {
        root.setId(9000L);
        root.setWorkspaceId(WORKSPACE);
        root.setConnectionId(grant.connectionId());
        root.setNativeId(500L);
        root.setServerId(PROVIDER);
        members = new GroupWorkspaceMembers(
                rosters,
                workspaceGroups,
                projectMembers,
                workspaces,
                states,
                syncLocks,
                locks,
                sourceLocks,
                connections,
                providers,
                otherLinks,
                fence);
        when(workspaces.findMemberWorkspaceId(grant.connectionId())).thenReturn(Optional.of(WORKSPACE));
        when(syncLocks.lockUsers(eq(WORKSPACE), any())).thenReturn(Optional.of(sync));
        when(sync.admits(grant.connectionId())).thenReturn(true);
        lenient().when(sync.workspaceId()).thenReturn(WORKSPACE);
        lenient().when(sync.active()).thenReturn(true);
        lenient().when(locks.hold(WORKSPACE, grant)).thenReturn(Optional.of(mock(LockedConnection.class)));
        lenient().when(connections.findActive(WORKSPACE, grant.connectionId())).thenReturn(Optional.of(connection));
        lenient().when(providers.findServerId(anyString(), anyString())).thenReturn(Optional.of(PROVIDER));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldIgnoreARemovalFromAnotherCopyOfTheSameGroup(boolean otherWorkspace) {
        if (otherWorkspace) root.setWorkspaceId(WORKSPACE + 1);
        else root.setConnectionId(grant.connectionId() + 1);

        members.left(grant, root, PERSON);

        verify(projectMembers, never()).deleteUnexplainedBelow(anyLong(), anyLong());
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldEndMembershipsAndSetRolesWhenTheConnectedGroupWasListedWhole() {
        when(rosters.roster(root.getId()))
                .thenReturn(List.of(new Entry(PERSON, true, false), new Entry(8, false, false)));

        members.synced(grant, root, true);

        verify(sourceLocks)
                .applyRoster(sync, grant, new ProviderMembers.Complete(Map.of(PERSON, Role.ADMIN, 8L, Role.MEMBER)));
    }

    @Test
    void shouldOnlyAddMembersWhenTheConnectedGroupWasNotListedWhole() {
        when(rosters.roster(root.getId())).thenReturn(List.of(new Entry(PERSON, true, false)));

        members.synced(grant, root, false);

        verify(sourceLocks).applyRoster(sync, grant, new ProviderMembers.Incomplete(Set.of(PERSON), Set.of()));
    }

    @Test
    void shouldForgetUnexplainedProjectRowsBeforeItDecidesWhenAPersonLeftTheConnectedGroup() {
        when(rosters.roster(root.getId())).thenReturn(List.of());

        members.left(grant, root, PERSON);

        var order = inOrder(projectMembers, rosters, sourceLocks);
        order.verify(projectMembers).deleteUnexplainedBelow(root.getId(), PERSON);
        order.verify(rosters).roster(root.getId());
        order.verify(sourceLocks).applyRoster(sync, grant, new ProviderMembers.One(PERSON, Optional.empty()));
    }

    @Test
    void shouldKeepProjectRowsWhenAPersonChangedInAGroupBelow() {
        when(rosters.roster(root.getId())).thenReturn(List.of(new Entry(PERSON, false, false)));

        members.changed(grant, root, PERSON);

        verify(projectMembers, never()).deleteUnexplainedBelow(anyLong(), anyLong());
        verify(sourceLocks).applyRoster(sync, grant, new ProviderMembers.One(PERSON, Optional.of(Role.MEMBER)));
    }

    @Test
    void shouldChangeNothingWhenTheLevelInTheConnectedGroupIsNotReadYet() {
        when(rosters.roster(root.getId())).thenReturn(List.of(new Entry(PERSON, false, true)));

        members.changed(grant, root, PERSON);

        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"another connection gives members", "the connection is gone", "only selected projects"})
    void shouldChangeNothingWhenTheConnectionMayNotGiveMemberships(String reason) {
        switch (reason) {
            case "another connection gives members" ->
                when(sync.admits(grant.connectionId())).thenReturn(false);
            case "the connection is gone" -> when(locks.hold(WORKSPACE, grant)).thenReturn(Optional.empty());
            default ->
                when(states.followsSelectedOnly(WORKSPACE, grant.connectionId()))
                        .thenReturn(true);
        }

        members.left(grant, root, PERSON);

        verify(projectMembers, never()).deleteUnexplainedBelow(anyLong(), anyLong());
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }
}
