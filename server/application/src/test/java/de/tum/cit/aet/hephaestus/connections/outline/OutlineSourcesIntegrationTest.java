package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class OutlineSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private OutlineSources sources;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineConnectionRepository outlineConnections;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("sources-" + UUID.randomUUID()));
    }

    /** Returns the managed copy. Spring Data merges a new connection, because its version is never null. */
    private Connection save(Connection connection, IntegrationState state) {
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldKeepADisconnectedOutlineSourceOutOfTheActiveOnes() {
        var mine = workspace();
        String subscription = UUID.randomUUID().toString();
        String url = "https://wiki.example.test";
        var connection = save(
                new Connection(
                        mine.getId(),
                        IntegrationKind.OUTLINE,
                        "team",
                        new ConnectionConfig.OutlineConfig(url, subscription, "private-route", Set.of())),
                IntegrationState.ACTIVE);
        long id = connection.getId();
        var source = sources.find(mine.getId(), id).orElseThrow();
        assertThat(source).isEqualTo(new OutlineSource(id, mine.getId(), true, url, url, "team", true));
        assertThat(source.toString()).doesNotContain("synthetic-credential", "private-route", subscription);
        assertThat(sources.findActive(mine.getId())).contains(source);
        assertThat(sources.find(workspace().getId(), id)).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(sources.findActive(mine.getId())).doesNotContain(source);
        assertThat(sources.find(mine.getId(), id))
                .contains(new OutlineSource(id, mine.getId(), false, url, url, "team", true));
    }

    /**
     * The Outline consumer resolves a delivery's subscription through the JSONB expression
     * index {@code ix_connection_outline_subscription}. Exercised against real Postgres because the
     * {@code ->>} operator, the quoted projection aliases, and the ACTIVE/OUTLINE predicates only
     * exist in native SQL — a mock cannot tell us the query parses, let alone that it isolates
     * tenants.
     */
    @Test
    void outlineSubscriptionLookup_isKeyedOnTheSubscriptionAndNeverCrossesWorkspaces() {
        Workspace mine = workspace();
        Workspace other = workspace();

        persistActiveOutline(mine, "sub-a", "key/route-a");
        persistActiveOutline(other, "sub-b", "key/route-b");
        entityManager.flush();
        entityManager.clear();

        var a = outlineConnections.findActiveBySubscriptionId("sub-a");
        assertThat(a).hasSize(1);
        assertThat(a.getFirst().getWorkspaceId()).isEqualTo(mine.getId());
        assertThat(a.getFirst().getRoute()).isEqualTo("key/route-a");

        var b = outlineConnections.findActiveBySubscriptionId("sub-b");
        assertThat(b).hasSize(1);
        assertThat(b.getFirst().getWorkspaceId()).isEqualTo(other.getId());
        assertThat(b.getFirst().getRoute()).isEqualTo("key/route-b");

        // A forged id matches nothing.
        assertThat(outlineConnections.findActiveBySubscriptionId("forged")).isEmpty();
    }

    /** A non-ACTIVE row is invisible to the webhook resolver: a disconnected workspace stops verifying. */
    @Test
    void outlineSubscriptionLookup_ignoresNonActiveConnections() {
        Workspace mine = workspace();
        Connection disconnected = new Connection(
                mine.getId(),
                IntegrationKind.OUTLINE,
                "https://outline.example.com/disconnected",
                new ConnectionConfig.OutlineConfig(
                        "https://outline.example.com", "sub-disconnected", "secret-x", Set.of()));
        ConnectionFixtures.reachState(disconnected, IntegrationState.UNINSTALLED);
        connections.save(disconnected);
        entityManager.flush();
        entityManager.clear();

        assertThat(outlineConnections.findActiveBySubscriptionId("sub-disconnected"))
                .isEmpty();
    }

    /**
     * The route projection and the heal read every ACTIVE Outline connection through this native query. A broken
     * filter or a renamed JSON key would refuse every live subscription within a minute, so it runs against real
     * Postgres.
     */
    @Test
    void activeOutlineRoutes_holdEveryActiveConnectionAndItsRoute() {
        Workspace mine = workspace();
        Workspace unrouted = workspace();
        Workspace disconnectedWorkspace = workspace();
        persistActiveOutline(mine, "sub-routed", "key/route-routed");
        persistActiveOutline(unrouted, "sub-unrouted", null);
        Connection disconnected = new Connection(
                disconnectedWorkspace.getId(),
                IntegrationKind.OUTLINE,
                "https://outline.example.com/sub-disconnected-route",
                new ConnectionConfig.OutlineConfig(
                        "https://outline.example.com", "sub-disconnected-route", "key/route-disconnected", Set.of()));
        ConnectionFixtures.reachState(disconnected, IntegrationState.UNINSTALLED);
        connections.save(disconnected);
        entityManager.flush();
        entityManager.clear();

        var routes = outlineConnections.findActiveRoutes().stream()
                .filter(row -> Set.of(mine.getId(), unrouted.getId(), disconnectedWorkspace.getId())
                        .contains(row.getWorkspaceId()))
                .toList();

        assertThat(routes)
                .extracting(
                        OutlineConnectionRepository.RouteRow::getWorkspaceId,
                        OutlineConnectionRepository.RouteRow::getRoute)
                .containsExactlyInAnyOrder(tuple(mine.getId(), "key/route-routed"), tuple(unrouted.getId(), null));
    }

    private void persistActiveOutline(Workspace ws, String subscriptionId, @Nullable String route) {
        Connection conn = new Connection(
                ws.getId(),
                IntegrationKind.OUTLINE,
                "https://outline.example.com/" + subscriptionId,
                new ConnectionConfig.OutlineConfig("https://outline.example.com", subscriptionId, route, Set.of()));
        ConnectionFixtures.reachState(conn, IntegrationState.ACTIVE);
        connections.save(conn);
    }
}
