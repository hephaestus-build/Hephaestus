package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountId;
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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkspaceOrganizationMembershipAdapterTest extends BaseUnitTest {
    private static final String LOGIN = "acme";
    private static final long ORG = 5L;
    private static final long WS = 3L;
    private static final long PROVIDER = 10L;
    private static final ActiveConnection CONFIRMED = withAccountId(gitHubApp(7L, 22L), 42L);
    private static final ActiveConnection HUB = gitHubApp(8L, 23L);

    private final WorkspaceLookup workspaces = mock();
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
            syncLocks,
            mock(),
            organizations,
            teams,
            locks,
            sourceLocks,
            new OrganizationConnections(sources, providers, links),
            mock(),
            fence);
    private final Organization organization = new Organization();

    @BeforeEach
    void setUp() {
        organization.setId(ORG);
        organization.setLogin(LOGIN);
        organization.setServerId(PROVIDER);
        organization.setNativeId(42L);
        when(organizations.findById(ORG)).thenReturn(Optional.of(organization));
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
                .when(providers.findServerId(source.kind().name(), source.serverUrl()))
                .thenReturn(Optional.of(PROVIDER));
    }

    @Test
    void shouldIgnoreAnotherConnectionEvenWhenTheOrganizationMatches() {
        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(CONFIRMED.fencingToken(), ORG, LOGIN));
        verifyNoInteractions(syncLocks, locks, sourceLocks, sources);
    }

    @Test
    void shouldRejectThePreviousRosterWhenDesignationChangesDuringAPartialSync() {
        when(workspaces.findMemberWorkspaceId(CONFIRMED.connectionId())).thenReturn(Optional.of(WS));
        when(sync.admits(CONFIRMED.connectionId())).thenReturn(false);
        adapter.onOrganizationMembershipsSynced(
                new OrganizationSyncedEvent(CONFIRMED.fencingToken(), ORG, LOGIN, false, Set.of(9L)));
        verifyNoInteractions(locks, sourceLocks, sources);
    }

    @Test
    void shouldRequireTheExactProviderAndOrganizationEvenBeforeTheOrganizationIsLinked() {
        connect(CONFIRMED);
        var event = OrganizationSyncedEvent.complete(CONFIRMED.fencingToken(), ORG, LOGIN);
        organization.setServerId(PROVIDER + 1);
        adapter.onOrganizationMembershipsSynced(event);
        organization.setServerId(PROVIDER);
        organization.setNativeId(43L);
        adapter.onOrganizationMembershipsSynced(event);
        organization.setNativeId(42L);
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.of(ORG + 1));
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
        when(links.organizationOf(eq(WS), any())).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(event);
        verify(sourceLocks).applyRoster(sync, CONFIRMED.fencingToken(), new ProviderMembers.Complete(Map.of()));
    }

    @Test
    void shouldGrantNothingWhenTheConnectionIsGone() {
        connect(CONFIRMED);
        var grant = CONFIRMED.fencingToken();
        when(locks.hold(WS, grant)).thenReturn(Optional.empty());
        adapter.onOrganizationMembershipsSynced(OrganizationSyncedEvent.complete(grant, ORG, LOGIN));
        verify(sourceLocks, never()).applyRoster(any(), any(), any());
    }

    @Test
    void shouldRequireALinkForAnInstallationWithoutAConfirmedNativeRoot() {
        connect(HUB);
        var event = OrganizationSyncedEvent.complete(HUB.fencingToken(), ORG, LOGIN);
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
        var changed = new MembershipChangedEvent(HUB.fencingToken(), ORG, LOGIN, 7L, "octocat", null);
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
        connect(CONFIRMED);
        doThrow(SyncRunLostException.class).when(fence).check();
        var event = OrganizationSyncedEvent.complete(CONFIRMED.fencingToken(), ORG, LOGIN);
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
                new OrganizationSyncedEvent(HUB.fencingToken(), ORG, LOGIN, false, Set.of(8L)));
        verify(sourceLocks)
                .applyRoster(sync, HUB.fencingToken(), new ProviderMembers.Incomplete(Set.of(7L, 8L), Set.of(8L)));
        verify(sourceLocks, never()).applyRoster(any(), any(), any(ProviderMembers.Complete.class));
    }
}
