package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Other tests leave connections behind, so each step compares with the count before it. */
class ConnectionProblemGaugeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private IntegrationCatalog tools;

    @Autowired
    private ConnectionProblemService problem;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveWorkspaceIds workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    private final Set<Long> ownWorkspaces = new HashSet<>();

    @Test
    @DisplayName("a refused credential counts until it is accepted again")
    void shouldCountARefusedCredentialUntilItRecovers() {
        Connection connection = connection();

        report(connection, false);
        assertThat(refused()).isEqualTo(1);

        report(connection, true);
        assertThat(refused()).isZero();
    }

    @Test
    @DisplayName("a disconnected connection and a suspended workspace do not count")
    void shouldCountOnlyActiveConnectionsOfActiveWorkspaces() {
        Connection disconnected = connection();
        Connection suspended = connection();
        report(disconnected, false);
        report(suspended, false);
        assertThat(refused()).isEqualTo(2);

        Connection current = connections
                .findByIdAndWorkspaceId(disconnected.getId(), disconnected.getWorkspaceId())
                .orElseThrow();
        ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        connections.save(current);
        assertThat(refused()).isEqualTo(1);

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getWorkspaceId());
        assertThat(refused()).isZero();
    }

    @Test
    @DisplayName("an active connection that this server cannot read does not stop the count of the others")
    void shouldCountTheOthersWhileAConnectionCannotBeRead() {
        Connection connection = connection();
        report(connection, false);
        ConnectionFixtures.storeUnreadable(jdbc, connections, connection.getWorkspaceId(), null);
        try {
            assertThat(refused()).isEqualTo(1);
        } finally {
            ConnectionFixtures.deleteUnreadable(jdbc, connection.getWorkspaceId());
        }
    }

    @Test
    @DisplayName("refused credentials in two workspaces add to one count")
    void shouldAddTheCountsOfAllWorkspaces() {
        report(connection(), false);
        report(connection(), false);

        assertThat(refused()).isEqualTo(2);
    }

    @Test
    @DisplayName("the series exist before the first problem, and their labels are closed sets")
    void shouldRegisterEverySeriesWithoutAWorkspace() {
        MeterRegistry meters = gauge();

        assertThat(meters.get(ConnectionMetricNames.CONNECTION_PROBLEMS).gauges())
                .hasSize(IntegrationKind.values().length * ConnectionProblemType.values().length)
                .allSatisfy(series -> assertThat(series.getId().getTags())
                        .extracting(Tag::getKey)
                        .containsExactly("kind", "problem"));
    }

    private void report(Connection connection, boolean recovered) {
        problem.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, recovered);
    }

    private double refused() {
        return gauge().get(ConnectionMetricNames.CONNECTION_PROBLEMS)
                .tags("kind", "slack", "problem", "credential_refused")
                .gauge()
                .value();
    }

    /** Counts the workspaces of this test only: connections of other tests get problems at the same time. */
    private MeterRegistry gauge() {
        MeterRegistry meters = new SimpleMeterRegistry();
        ActiveWorkspaceIds own = mock(ActiveWorkspaceIds.class);
        when(own.activeWorkspaceIds())
                .thenAnswer(call -> workspaces.activeWorkspaceIds().stream()
                        .filter(ownWorkspaces::contains)
                        .toList());
        var gauges = new StoredGauges(meters, Clock.systemUTC());
        new ConnectionProblemGauge(connections, own, tools, gauges);
        gauges.sample();
        return meters;
    }

    private Connection connection() {
        String suffix = UUID.randomUUID().toString();
        Workspace workspace = createWorkspace(
                "gauge-" + suffix, "Gauge test", "gauge-org", AccountType.ORG, persistUser("gauge-" + suffix));
        ownWorkspaces.add(workspace.getId());
        Connection connection = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T" + suffix, "Gauge test", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.save(connection);
    }
}
