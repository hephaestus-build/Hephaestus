package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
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
    private ConnectionsOfOrganization organization;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @UnboundEntryPoint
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

    @UnboundEntryPoint
    @Test
    @DisplayName("a disconnected connection and a suspended workspace do not count")
    void shouldCountOnlyActiveConnectionsOfActiveWorkspaces() {
        double before = refused();
        Connection disconnected = connection();
        Connection suspended = connection();
        report(disconnected, false);
        report(suspended, false);
        assertThat(refused()).isEqualTo(before + 2);

        inWorkspaceOf(disconnected, () -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(disconnected.getId(), disconnected.getWorkspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
            connections.save(current);
        });
        assertThat(refused()).isEqualTo(before + 1);

        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getWorkspaceId());
        assertThat(refused()).isEqualTo(before);
    }

    @UnboundEntryPoint
    @Test
    @DisplayName("an active connection that this server cannot read does not stop the count of the others")
    void shouldCountTheOthersWhileAConnectionCannotBeRead() {
        double before = refused();
        Connection connection = connection();
        report(connection, false);
        inWorkspaceOf(
                connection,
                () -> ConnectionFixtures.storeUnreadable(jdbc, connections, connection.getWorkspaceId(), null));
        try {
            assertThat(refused()).isEqualTo(before + 1);
        } finally {
            inWorkspaceOf(connection, () -> ConnectionFixtures.deleteUnreadable(jdbc, connection.getWorkspaceId()));
        }
    }

    @UnboundEntryPoint
    @Test
    @DisplayName("refused credentials in two workspaces add to one count")
    void shouldAddTheCountsOfAllWorkspaces() {
        double before = refused();
        report(connection(), false);
        report(connection(), false);

        assertThat(refused()).isEqualTo(before + 2);
    }

    @UnboundEntryPoint
    @Test
    @DisplayName("the series exist before the first problem, and their labels are closed sets")
    void shouldRegisterEverySeriesWithoutAWorkspace() {
        MeterRegistry meters = gauge();

        assertThat(meters.get(ConnectionMetricNames.CONNECTION_PROBLEMS).gauges())
                .hasSize(tools.readableKinds().size() * ConnectionProblemType.values().length)
                .allSatisfy(series -> assertThat(series.getId().getTags())
                        .extracting(Tag::getKey)
                        .containsExactly("kind", "problem"));
    }

    private void report(Connection connection, boolean recovered) {
        inWorkspaceOf(
                connection,
                () -> problem.report(
                        connection.getId(),
                        connection.getWorkspaceId(),
                        ConnectionProblemType.CREDENTIAL_REFUSED,
                        recovered));
    }

    private void inWorkspaceOf(Connection connection, Runnable action) {
        fixtureSql
                .first()
                .bind()
                .run(() ->
                        OrganizationJobs.workspace(connection.getWorkspaceId()).run(action));
    }

    private double refused() {
        return gauge().get(ConnectionMetricNames.CONNECTION_PROBLEMS)
                .tags("kind", "slack", "problem", "credential_refused")
                .gauge()
                .value();
    }

    private MeterRegistry gauge() {
        MeterRegistry meters = new SimpleMeterRegistry();
        var gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
        new ConnectionProblemGauge(applicationConnections, organization, workspaces, tools, gauges);
        gauges.sample();
        return meters;
    }

    private Connection connection() {
        return fixtureSql.first().bind().call(this::connected);
    }

    private Connection connected() {
        String suffix = UUID.randomUUID().toString();
        Workspace workspace = createWorkspace(
                "gauge-" + suffix, "Gauge test", "gauge-org", AccountType.ORG, persistUser("gauge-" + suffix));
        Connection connection =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T" + suffix, "Gauge test", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.save(connection);
    }
}
