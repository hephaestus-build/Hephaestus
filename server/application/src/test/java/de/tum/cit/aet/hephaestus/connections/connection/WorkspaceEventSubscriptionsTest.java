package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.figma.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.SlackDeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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

    @Mock
    private ConnectionHooks hooks;

    private WorkspaceEventSubscriptions subscriptions;

    @BeforeEach
    void setUp() {
        subscriptions = new WorkspaceEventSubscriptions(
                workspaces,
                connections,
                List.of(
                        new GitHubDeliveryRoute(workspaces),
                        new GitLabDeliveryRoute(hooks),
                        new SlackDeliveryRoute(),
                        new OutlineDeliveryRoute(hooks)));
        lenient().when(workspaces.admitted(WS)).thenReturn(Optional.of(new Admitted(WS, "acme")));
        lenient().when(workspaces.monitoredRepositories(WS)).thenReturn(Set.of());
    }

    private void monitorsGitHubRepository() {
        lenient().when(workspaces.monitoredRepositories(WS)).thenReturn(Set.of("acme/app"));
        lenient().when(workspaces.monitoring("acme/app")).thenReturn(List.of(WS));
        connection(IntegrationKind.GITHUB, new GitHubAppConfig(1L, "acme", "https://github.com"));
    }

    @Test
    void shouldReachTheWorkspaceThatMonitorsTheRepository() {
        monitorsGitHubRepository();

        assertThat(subscriptions.subscribers("github.acme.app.issues", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("github.acme.other.issues", Map.of()))
                .isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheOrganizationForAnOrganizationEvent() {
        monitorsGitHubRepository();
        when(workspaces.ofAccount("acme")).thenReturn(List.of(WS));

        assertThat(subscriptions.subscribers("github.acme.?.organization", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
    }

    @Test
    void shouldReachNoWorkspaceWithAnInstallationEvent() {
        assertThat(subscriptions.subscribers("github.?.?.installation", Map.of()))
                .isEmpty();
    }

    @Test
    void shouldNotReachAWorkspaceThatTheScopeDoesNotAdmit() {
        monitorsGitHubRepository();
        when(workspaces.admitted(WS)).thenReturn(Optional.empty());

        assertThat(subscriptions.subscribers("github.acme.app.issues", Map.of()))
                .isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfTheGitLabConnectionAlone() {
        connection(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.test", 1L, null));

        assertThat(subscriptions.subscribers("gitlab.?connection.42.push", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("gitlab.?connection.43.push", Map.of()))
                .isEmpty();
    }

    @Test
    void shouldReachNoWorkspaceWhenTheAdapterRegistersNoRoute() {
        connection(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.test", 1L, null));
        subscriptions = new WorkspaceEventSubscriptions(
                workspaces, connections, List.of(new GitHubDeliveryRoute(workspaces), new SlackDeliveryRoute()));

        assertThat(subscriptions.subscribers("gitlab.?connection.42.push", Map.of()))
                .isEmpty();
    }

    @Test
    void shouldReachTheWorkspaceOfAProviderThatThisCodeDoesNotName() {
        connection(IntegrationKind.FIGMA, new FigmaConfig());
        subscriptions = new WorkspaceEventSubscriptions(workspaces, connections, List.of(new FileRoute()));

        assertThat(subscriptions.subscribers("figma.file-42.update", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("figma.file-43.update", Map.of())).isEmpty();
    }

    /** A provider whose adapter exists only here. */
    private static final class FileRoute implements DeliveryRoute {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.FIGMA;
        }

        @Override
        public Set<String> filters(ConnectionView connection, Admitted workspace) {
            return Set.of("figma.file-" + connection.id() + ".>");
        }

        @Override
        public boolean matches(ConnectionConfig config, IntegrationRef connection, Map<String, String> headers) {
            return true;
        }
    }

    @Test
    void shouldReachTheWorkspaceThatHoldsTheOutlineSubscriptionOnTheVerifiedRoute() {
        var admitted = holder(WS, "key/route");
        lenient()
                .when(hooks.holders(HookSet.Target.SUBSCRIPTION, "sub-1"))
                .thenReturn(List.of(holder(8L, "key/other-route"), holder(9L, "key/refused-route"), admitted));
        lenient().when(workspaces.admitted(8L)).thenReturn(Optional.of(new Admitted(8L, "other")));

        assertThat(subscriptions.subscribers("outline.sub-1.documents~update", verified("key/route")))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("outline.sub-1.documents~update", verified("key/refused-route")))
                .as("workspace 9 is not admitted")
                .isEmpty();
        assertThat(subscriptions.subscribers("outline.sub-1.documents~update", verified("key/no-route")))
                .isEmpty();
        assertThat(subscriptions.subscribers("outline.sub-1.documents~update", Map.of()))
                .isEmpty();
        assertThat(subscriptions.subscribers("outline.sub-2.documents~update", verified("key/route")))
                .isEmpty();
        assertThat(subscriptions.subscribers("outline.sub-1.documents.update", verified("key/route")))
                .isEmpty();
    }

    private static Map<String, String> verified(String route) {
        return Map.of(OutlineDeliveryRoute.ROUTE, route);
    }

    private static ConnectionHooks.Holder holder(long workspaceId, String route) {
        return new ConnectionHooks.Holder(
                workspaceId, 42L, new HookSet.Hook(UUID.randomUUID(), null, "sub-1", null), route);
    }

    @Test
    void shouldReachTheWorkspaceOfTheSlackTeam() {
        connection(IntegrationKind.SLACK, new SlackConfig("T1", null, null));

        assertThat(subscriptions.subscribers("slack.T1.C1.message", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("slack.T2.C1.message", Map.of())).isEmpty();
    }

    @Test
    void shouldReachAPausedWorkspaceWithARemovalNoticeAlone() {
        connection(IntegrationKind.SLACK, new SlackConfig("T1", null, null));
        when(workspaces.admitted(WS)).thenReturn(Optional.empty());
        when(workspaces.admittedForRemoval(WS)).thenReturn(Optional.of(new Admitted(WS, "acme")));

        assertThat(subscriptions.subscribers("slack.T1.workspace.app_uninstalled", Map.of()))
                .containsExactly(new Subscription(WS, 42L));
        assertThat(subscriptions.subscribers("slack.T1.C1.message", Map.of())).isEmpty();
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
