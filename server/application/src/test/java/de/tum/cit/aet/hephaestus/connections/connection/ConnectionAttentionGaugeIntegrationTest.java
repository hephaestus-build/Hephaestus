package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Other tests leave connections behind, so each step compares with the count before it. */
class ConnectionAttentionGaugeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private IntegrationAttentionService attention;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private JdbcTemplate jdbc;

    /** Micrometer holds a gauge's source weakly, so the test keeps it. */
    private ConnectionAttentionGauge registered;

    @Test
    @DisplayName("a refused credential counts until it is accepted again")
    void shouldCountARefusedCredentialUntilItRecovers() {
        Connection connection = connection();
        double before = refused();

        report(connection, false);
        assertThat(refused()).isEqualTo(before + 1);

        report(connection, true);
        assertThat(refused()).isEqualTo(before);
    }

    @Test
    @DisplayName("a disconnected connection and a suspended workspace do not count")
    void shouldCountOnlyActiveConnectionsOfActiveWorkspaces() {
        double before = refused();
        Connection disconnected = connection();
        Connection suspended = connection();
        report(disconnected, false);
        report(suspended, false);
        assertThat(refused()).isEqualTo(before + 2);

        Connection current = connections
                .findByIdAndWorkspaceId(
                        disconnected.getId(), disconnected.getWorkspace().getId())
                .orElseThrow();
        ConnectionFixtures.reachState(current, IntegrationState.UNINSTALLED);
        connections.save(current);
        assertThat(refused()).isEqualTo(before + 1);

        jdbc.update(
                "UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?",
                suspended.getWorkspace().getId());
        assertThat(refused()).isEqualTo(before);
    }

    @Test
    @DisplayName("refused credentials in two workspaces add to one count, which returns nothing else")
    void shouldReturnOnlyACountAcrossWorkspaces() {
        double before = refused();
        report(connection(), false);
        report(connection(), false);

        assertThat(refused()).isEqualTo(before + 2);
        assertThat(connections.countAttentionByKindAndProblem())
                .filteredOn(count ->
                        count.kind() == IntegrationKind.SLACK && count.problem() == Problem.CREDENTIAL_REVOKED)
                .containsExactly(new ConnectionRepository.AttentionCount(
                        IntegrationKind.SLACK, Problem.CREDENTIAL_REVOKED, (long) before + 2));
    }

    @Test
    @DisplayName("the series exist before the first problem, and their labels are closed sets")
    void shouldRegisterEverySeriesWithoutAWorkspace() {
        MeterRegistry meters = gauge();

        assertThat(meters.get(ConnectionMetrics.CONNECTION_ATTENTION).gauges())
                .hasSize(IntegrationKind.values().length * Problem.values().length)
                .allSatisfy(series -> assertThat(series.getId().getTags())
                        .extracting(Tag::getKey)
                        .containsExactly("kind", "problem"));
    }

    private void report(Connection connection, boolean recovered) {
        attention.report(
                connection.getId(), connection.getWorkspace().getId(), Problem.CREDENTIAL_REVOKED, recovered);
    }

    /** A new gauge each time, because one gauge keeps its sample for ten seconds. */
    private double refused() {
        return gauge()
                .get(ConnectionMetrics.CONNECTION_ATTENTION)
                .tags("kind", "slack", "problem", "credential_revoked")
                .gauge()
                .value();
    }

    private MeterRegistry gauge() {
        MeterRegistry meters = new SimpleMeterRegistry();
        registered = new ConnectionAttentionGauge(connections, meters);
        return meters;
    }

    private Connection connection() {
        String suffix = UUID.randomUUID().toString();
        Workspace workspace = createWorkspace(
                "gauge-" + suffix, "Gauge test", "gauge-org", AccountType.ORG, persistUser("gauge-" + suffix));
        Connection connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                "T" + suffix,
                new ConnectionConfig.SlackConfig("T" + suffix, "Gauge test", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.save(connection);
    }
}
