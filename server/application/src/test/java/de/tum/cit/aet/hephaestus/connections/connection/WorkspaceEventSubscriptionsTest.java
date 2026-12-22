package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A delivery reaches the workspaces whose subscription its subject matches, and no other. */
class WorkspaceEventSubscriptionsTest extends BaseUnitTest {

    private static final long WS = 7L;

    @Mock
    private WorkspaceEventScope workspaces;

    @Mock
    private ConnectionQueries connections;

    private WorkspaceEventSubscriptions subscriptions;

    @BeforeEach
    void setUp() {
        subscriptions = new WorkspaceEventSubscriptions(workspaces, connections, true, true, true);
        lenient().when(workspaces.admitted(WS)).thenReturn(Optional.of(new Admitted(WS, "acme")));
        lenient().when(workspaces.monitoredRepositories(WS)).thenReturn(Set.of());
    }

    private void monitorsGitHubRepository() {
        lenient().when(workspaces.monitoredRepositories(WS)).thenReturn(Set.of("acme/app"));
        lenient().when(workspaces.monitoring("acme/app")).thenReturn(List.of(WS));
        connection(
                IntegrationKind.GITHUB,
                new ConnectionConfig.GitHubAppConfig(1L, "acme", "https://github.com", Set.of()));
    }

    @Test
    void shouldReachTheWorkspaceThatMonitorsTheRepository() {
        monitorsGitHubRepository();

        assertThat(subscriptions.subscribers("github.acme.app.issues")).containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("github.acme.other.issues")).isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheOrganizationForAnOrganizationEvent() {
        monitorsGitHubRepository();
        when(workspaces.ofAccount("acme")).thenReturn(List.of(WS));

        assertThat(subscriptions.subscribers("github.acme.?.organization")).containsExactly(new Subscription(WS, 42L));
    }

    @Test
    void shouldReachNoWorkspaceWithAnInstallationEvent() {
        assertThat(subscriptions.subscribers("github.?.?.installation")).isEmpty();
    }

    @Test
    void shouldNotReachAWorkspaceThatTheScopeDoesNotAdmit() {
        monitorsGitHubRepository();
        when(workspaces.admitted(WS)).thenReturn(Optional.empty());

        assertThat(subscriptions.subscribers("github.acme.app.issues")).isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheGitLabConnectionAlone() {
        connection(
                IntegrationKind.GITLAB,
                new ConnectionConfig.GitLabConfig("https://gitlab.test", 1L, null, Set.of(), null));

        assertThat(subscriptions.subscribers("gitlab.?connection.42.push")).containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("gitlab.?connection.43.push")).isEmpty();
    }

    @Test
    void shouldNotReachAGitLabWorkspaceWhenTheAdapterIsDisabled() {
        subscriptions = new WorkspaceEventSubscriptions(workspaces, connections, true, true, false);

        assertThat(subscriptions.subscribers("gitlab.?connection.42.push")).isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheOutlineSubscription() {
        connection(
                IntegrationKind.OUTLINE,
                new ConnectionConfig.OutlineConfig("https://o.test", "sub-1", "route", Set.of()));

        assertThat(subscriptions.subscribers("outline.sub-1.documents~update"))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("outline.sub-2.documents~update")).isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheSlackTeam() {
        connection(IntegrationKind.SLACK, new ConnectionConfig.SlackConfig("T1", null, null, Set.of()));

        assertThat(subscriptions.subscribers("slack.T1.C1.message")).containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("slack.T2.C1.message")).isEmpty();
    }

    @Test
    void shouldReachAPausedWorkspaceWithARemovalNoticeAlone() {
        connection(IntegrationKind.SLACK, new ConnectionConfig.SlackConfig("T1", null, null, Set.of()));
        when(workspaces.admitted(WS)).thenReturn(Optional.empty());
        when(workspaces.admittedForRemoval(WS)).thenReturn(Optional.of(new Admitted(WS, "acme")));

        assertThat(subscriptions.subscribers("slack.T1.workspace.app_uninstalled"))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("slack.T1.C1.message")).isEmpty();
    }

    private void connection(IntegrationKind kind, ConnectionConfig config) {
        var connection = new ConnectionView(42L, kind, IntegrationState.ACTIVE, config, null, null);
        lenient().when(connections.findByWorkspaceId(WS)).thenReturn(List.of(connection));
        for (IntegrationState state : IntegrationState.values()) {
            lenient()
                    .when(connections.findWorkspaceIdsByKindAndState(kind, state))
                    .thenReturn(List.of(WS));
        }
    }
}
