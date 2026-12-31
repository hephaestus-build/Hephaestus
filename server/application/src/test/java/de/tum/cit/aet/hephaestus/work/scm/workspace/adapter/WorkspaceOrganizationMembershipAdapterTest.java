package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkspaceOrganizationMembershipAdapterTest extends BaseUnitTest {
    private static final String GROUP = "course/intro";
    private static final long ORG = 5L;
    private static final long WS = 3L;
    private static final long PROVIDER = 10L;
    private static final ActiveConnection LAB = gitLab(7L, 42L, "https://gitlab.example.org");
    private static final ActiveConnection HUB = gitHubApp(8L, 23L);

    private final WorkspaceLookup workspaces = mock();
    private final WorkspaceSyncStates states = mock();
    private final ProviderSyncLocks syncLocks = mock();
    private final ProviderSync sync = mock();
    private final OrganizationRepository organizations = mock();
    private final TeamMembershipRepository teams = mock();
    private final ConnectionLocks locks = mock();
    private final RepositorySourceLocks sourceLocks = mock();
    private final ActiveConnections sources = mock();
    private final GitProviderRegistry providers = mock();
    private final SyncRunFence fence = mock();
    private final WorkspaceRoots.Organizations links = mock();
    private final WorkspaceOrganizationMembershipAdapter adapter = new WorkspaceOrganizationMembershipAdapter(
            workspaces,
            states,
            syncLocks,
            mock(),
            organizations,
            teams,
            locks,
            sourceLocks,
            new OrganizationConnections(sources, providers, links),
            mock(),
            fence);
    private final Organization group = new Organization();

    @BeforeEach
    void setUp() {
        group.setId(ORG);
        group.setLogin(GROUP);
        group.setProviderId(PROVIDER);
        group.setNativeId(42L);
        when(organizations.findById(ORG)).thenReturn(Optional.of(group));
        lenient().when(syncLocks.lockUsers(eq(WS), any())).thenReturn(Optional.of(sync));
        lenient().when(sync.workspaceId()).thenReturn(WS);
    }

    private void connect(ActiveConnection source) {
        long connection = source.connectionId();
        var grant = source.fencingToken();
        when(workspaces.findMemberWorkspaceId(connection)).thenReturn(Optional.of(WS));
        when(sync.admits(connection)).thenReturn(true);
        lenient().when(locks.hold(WS, grant)).thenReturn(Optional.of(new LockedConnection(grant, 0)));
        lenient().when(sources.findActive(WS, connection)).thenReturn(Optional.of(source));
        lenient()
                .when(providers.findProviderId(source.kind().name(), source.serverUrl()))
                .thenReturn(Optional.of(PROVIDER));
    }

    @Test
    void shouldIgnoreAnotherConnectionEvenWhenTheGroupAndLoginMatch() {
        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(LAB.fencingToken(), ORG, GROUP));
        verifyNoInteractions(syncLocks, locks, sourceLocks, sources);
    }

    @Test
    void shouldRejectThePreviousRosterWhenDesignationChangesDuringAPartialSync() {
        when(workspaces.findMemberWorkspaceId(LAB.connectionId())).thenReturn(Optional.of(WS));
        when(sync.admits(LAB.connectionId())).thenReturn(false);
        adapter.onOrganizationMembershipsSynced(
                new OrganizationSyncedEvent(LAB.fencingToken(), ORG, GROUP, false, Set.of(9L)));
        verifyNoInteractions(locks, sourceLocks, sources);
    }

    @Test
    void shouldRequireTheExactProviderAndGroupEvenBeforeTheOrganizationIsLinked() {
        connect(LAB);
        var event = OrganizationSyncedEvent.complete(LAB.fencingToken(), ORG, GROUP);
        group.setProviderId(PROVIDER + 1);
        adapter.onOrganizationMembershipsSynced(event);
        group.setProviderId(PROVIDER);
        group.setNativeId(43L);
        adapter.onOrganizationMembershipsSynced(event);
        group.setNativeId(42L);
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.of(ORG + 1));
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks).applyRoster(sync, LAB.fencingToken(), new ProviderMembers.Complete(Map.of()));
    }

    @Test
    void shouldGrantNothingFromAGitLabGroupWhoseConnectionIsGoneOrWhichSelectedItsProjects() {
        connect(LAB);
        var grant = LAB.fencingToken();
        var event = OrganizationSyncedEvent.complete(grant, ORG, GROUP);
        when(states.followsSelectedOnly(WS, LAB.connectionId())).thenReturn(true);
        adapter.onOrganizationMembershipsSynced(event);
        when(locks.hold(WS, grant)).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldRequireALinkForAnInstallationWithoutAConfirmedNativeRoot() {
        connect(HUB);
        var event = OrganizationSyncedEvent.complete(HUB.fencingToken(), ORG, GROUP);
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.of(ORG));
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks).applyRoster(sync, HUB.fencingToken(), new ProviderMembers.Complete(Map.of()));
    }

    @Test
    void shouldOnlyLowerOrEndMembershipWhenTheWorkspaceIsPaused() {
        connect(HUB);
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.of(ORG));
        var changed = new MembershipChangedEvent(HUB.fencingToken(), ORG, GROUP, 7L, "octocat", null);
        when(teams.findDistinctUserIdsOfTeams(ORG)).thenReturn(Set.of(7L)).thenReturn(Set.of());
        when(sync.active()).thenReturn(false);
        when(sourceLocks.applyRoster(eq(sync), eq(HUB.fencingToken()), any())).thenReturn(1);
        adapter.onMemberRemoved(changed);
        adapter.onMemberRemoved(changed);
        verify(sourceLocks)
                .applyRoster(sync, HUB.fencingToken(), new ProviderMembers.AtMost(7L, ProviderMembers.Role.MEMBER));
        verify(sourceLocks).applyRoster(sync, HUB.fencingToken(), new ProviderMembers.One(7L, Optional.empty()));
    }

    @Test
    void shouldStopBeforeApplyingTheRosterOfALostRun() {
        connect(LAB);
        doThrow(SyncRunLostException.class).when(fence).check();
        var event = OrganizationSyncedEvent.complete(LAB.fencingToken(), ORG, GROUP);
        assertThatThrownBy(() -> adapter.onOrganizationMembershipsSynced(event))
                .isInstanceOf(SyncRunLostException.class);
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldEndNoMembershipWhenTheListOfGitHubMembersIsIncomplete() {
        connect(HUB);
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.of(ORG));
        when(teams.findDistinctUserIdsOfTeams(ORG)).thenReturn(Set.of(7L, 8L));
        adapter.onOrganizationMembershipsSynced(
                new OrganizationSyncedEvent(HUB.fencingToken(), ORG, GROUP, false, Set.of(8L)));
        verify(sourceLocks)
                .applyRoster(sync, HUB.fencingToken(), new ProviderMembers.Incomplete(Set.of(7L, 8L), Set.of(8L)));
        verify(sourceLocks, never()).applyRoster(any(), any(), any(ProviderMembers.Complete.class));
    }
}
