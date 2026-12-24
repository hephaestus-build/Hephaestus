package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops.StoppedProjects;
import de.tum.cit.aet.hephaestus.work.sync.push.SyncEventHint;
import de.tum.cit.aet.hephaestus.work.sync.push.SyncEventHubFixture;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.StoppedRepositories.Stop;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.Disposable;
import tools.jackson.databind.ObjectMapper;

class ActiveGitLabStopsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SERVER = "https://gitlab-stops.example.test";
    private static final String OTHER_SERVER = "https://gitlab-stops-other.example.test";
    private static final long PROJECT = 7001L;
    private static final long OTHER_PROJECT = 7002L;
    private static final Duration STREAM_WAIT = Duration.ofSeconds(10);
    // The hub waits this long for more changes before it writes. Silence must span that window.
    private static final Duration QUIET_WINDOW = SyncEventHubFixture.COALESCE_WINDOW.multipliedBy(5);

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void shouldKeepOneReceiptForEachStoppedProjectOfTheWorkspaceUntilItIsIncludedAgain() {
        var own = connected("one");
        var other = connected("two");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID kept = UUID.randomUUID();
        assertThat(stops.stop(own.getId(), OTHER_PROJECT, kept)).isTrue();
        assertThat(stops.stop(other.getId(), PROJECT, kept)).isTrue();

        assertThat(stops.stop(own.getId(), PROJECT, first)).isTrue();
        assertThat(stopped(own).receipt(PROJECT)).contains(first);
        assertThat(stops.stop(own.getId(), PROJECT, second)).isTrue();
        assertThat(stopped(own).receipt(PROJECT))
                .as("a new Stop replaces the receipt")
                .contains(second);
        assertThat(stops.stop(own.getId(), PROJECT, null)).isTrue();
        assertThat(stopped(own).excludes(PROJECT))
                .as("a spent receipt keeps the stop")
                .isTrue();
        assertThat(stopped(own).receipt(PROJECT)).isEmpty();
        assertThat(stops.include(own.getId(), PROJECT)).isTrue();
        assertThat(stopped(own).stops()).containsExactly(new Stop(OTHER_PROJECT, kept));

        // A recovery can have no stop to spend.
        assertThat(stops.stop(own.getId(), PROJECT, null)).isTrue();
        assertThat(stopped(own).stops())
                .containsExactlyInAnyOrder(new Stop(PROJECT, null), new Stop(OTHER_PROJECT, kept));
        assertThat(stopped(other).stops()).as("the other workspace").containsExactly(new Stop(PROJECT, kept));
    }

    @Test
    void shouldFindTheRegisteredServerWhenTheWorkspaceConnectedAsTheServerConnectsIt() {
        String server = "https://gitlab-stops-" + UUID.randomUUID() + ".example.test";
        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.GITLAB, server))
                .isEmpty();
        var workspace = workspace("registered");
        connect.withToken(
                workspace.getId(),
                new GitLabConfig(server, 42L, null),
                workspace.getAccountLogin(),
                "synthetic-first",
                UUID.randomUUID().toString());

        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.GITLAB, server))
                .isPresent();
        UUID receipt = UUID.randomUUID();
        assertThat(stops.stop(workspace.getId(), PROJECT, receipt)).isTrue();
        assertThat(stopped(workspace))
                .isEqualTo(new StoppedProjects(
                        active(workspace).fencingToken(), server, List.of(new Stop(PROJECT, receipt))));
    }

    @Test
    void shouldKeepTheStopWhenTheTokenChangesOrTheWorkspaceConnectsTheServerAgain() {
        var workspace = connected("again");
        UUID receipt = UUID.randomUUID();
        stops.stop(workspace.getId(), PROJECT, receipt);

        ConnectionFixtures.storeToken(
                tokens, connections, workspace.getId(), IntegrationKind.GITLAB, "synthetic-second");
        assertThat(stopped(workspace).receipt(PROJECT))
                .as("after a token change")
                .contains(receipt);

        var ended = disconnect(workspace);
        assertThat(stops.find(workspace.getId())).as("without a connection").isEmpty();
        assertThat(stops.stop(workspace.getId(), OTHER_PROJECT, receipt)).isFalse();
        assertThat(stops.include(workspace.getId(), PROJECT)).isFalse();

        reconnect(ended);
        assertThat(stopped(workspace).stops())
                .as("after the erasure of the ended connection and a reconnect")
                .containsExactly(new Stop(PROJECT, receipt));
    }

    @Test
    void shouldNotStopTheSameProjectNumberOnAnotherServer() {
        var workspace = connected("servers");
        UUID receipt = UUID.randomUUID();
        stops.stop(workspace.getId(), PROJECT, receipt);
        var first = disconnect(workspace);

        connectTo(workspace, OTHER_SERVER);
        assertThat(stopped(workspace).stops()).isEmpty();
        stops.stop(workspace.getId(), OTHER_PROJECT, null);
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(OTHER_PROJECT, null));

        disconnect(workspace);
        reconnect(first);
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, receipt));
    }

    /** Row security hides every stop from a transaction that bound no workspace. That must not read as "not stopped". */
    @Test
    void shouldSeeTheStopInATransactionThatBoundNoWorkspace() {
        var workspace = connected("unbound");
        stops.stop(workspace.getId(), PROJECT, null);

        Boolean stopped = transactions.execute(
                status -> stops.find(workspace.getId()).orElseThrow().excludes(PROJECT));

        assertThat(stopped).isTrue();
    }

    @Test
    void shouldListTheStopsOfAPausedWorkspace() {
        var workspace = connected("paused");
        stops.stop(workspace.getId(), PROJECT, null);

        workspaceLifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(stopped(workspace).excludes(PROJECT)).isTrue();
    }

    @Test
    @WithAdminUser
    void shouldPushAStopToOpenStatusPagesOnlyAfterItsTransactionCommits() {
        var workspace = connected("push");
        ensureAdminMembership(workspace);
        long connectionId = active(workspace).getId();
        UUID first = UUID.randomUUID();
        // Written beside the service, so that no hint of it is on its way.
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO stopped_repository (workspace_id, provider_id, native_id, receipt)
                SELECT ?, id, ?, ? FROM identity_provider WHERE type = 'GITLAB' AND server_url = ?
                """, workspace.getId(), PROJECT, first, SERVER);

        List<ServerSentEvent<String>> events = new CopyOnWriteArrayList<>();
        Disposable subscription = webTestClient
                .get()
                .uri("/workspaces/{slug}/sync/events", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
                .getResponseBody()
                .subscribe(events::add);
        try {
            await().atMost(STREAM_WAIT)
                    .untilAsserted(() -> assertThat(events).anyMatch(event -> "connected".equals(event.comment())));

            transactions.executeWithoutResult(status -> {
                assertThat(stops.stop(workspace.getId(), PROJECT, null)).isTrue();
                assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, null));
                assertNoResourcesHint(events, connectionId);
                status.setRollbackOnly();
            });
            assertThat(stopped(workspace).receipt(PROJECT)).contains(first);
            assertNoResourcesHint(events, connectionId);

            // Only the receipt changes: the same project was stopped again.
            UUID second = UUID.randomUUID();
            assertThat(stops.stop(workspace.getId(), PROJECT, second)).isTrue();

            await().atMost(STREAM_WAIT)
                    .untilAsserted(() ->
                            assertThat(resourcesHints(events, connectionId)).isEqualTo(1));
            assertThat(stopped(workspace).receipt(PROJECT)).contains(second);
        } finally {
            subscription.dispose();
        }
    }

    private void assertNoResourcesHint(List<ServerSentEvent<String>> events, long connectionId) {
        await().during(QUIET_WINDOW)
                .atMost(STREAM_WAIT)
                .untilAsserted(
                        () -> assertThat(resourcesHints(events, connectionId)).isZero());
    }

    private long resourcesHints(List<ServerSentEvent<String>> events, long connectionId) {
        return events.stream()
                .filter(event -> isResourcesHint(event, connectionId))
                .count();
    }

    private boolean isResourcesHint(ServerSentEvent<String> event, long connectionId) {
        String data = event.data();
        if (!"sync".equals(event.event()) || data == null) return false;
        SyncEventHint hint = objectMapper.readValue(data, SyncEventHint.class);
        return "resources".equals(hint.scope()) && hint.connectionId() == connectionId;
    }

    private StoppedProjects stopped(Workspace workspace) {
        return stops.find(workspace.getId()).orElseThrow();
    }

    private Workspace workspace(String name) {
        String slug = "stops-" + name + "-" + UUID.randomUUID().toString().substring(0, 8);
        return workspaces.saveAndFlush(
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug).build());
    }

    private Workspace connected(String name) {
        var workspace = workspace(name);
        connectTo(workspace, SERVER);
        return workspace;
    }

    /** An active connection as the database holds it, without the work that an activation starts. */
    private void connectTo(Workspace workspace, String server) {
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, server)
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, server));
        }
        WorkspaceTestFixtures.connectGitLab(connections, workspace, server);
    }

    private Connection active(Workspace workspace) {
        return connections.findActive(workspace.getId(), IntegrationKind.GITLAB).orElseThrow();
    }

    /** Both steps of a disconnect: the connection ends, and then the data that it brought is erased. */
    private Connection disconnect(Workspace workspace) {
        var connection = active(workspace);
        lifecycle.disconnect(
                connection,
                new Cause(
                        "DISCONNECT", "SYSTEM", "stops-test", UUID.randomUUID().toString(), null),
                mock(ConnectionStrategy.class));
        assertThat(erasures.eraseDue(workspace.getId(), connection.getId()))
                .as("the second step ran")
                .isTrue();
        return connection;
    }

    private void reconnect(Connection ended) {
        ConnectionFixtures.connect(
                lifecycle, connections.findById(ended.getId()).orElseThrow());
    }
}
