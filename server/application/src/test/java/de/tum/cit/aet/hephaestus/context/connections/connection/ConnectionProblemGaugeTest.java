package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionsOfOrganizationFixture.organization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.ActiveConnectionRow;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ConnectionProblemGaugeTest extends BaseUnitTest {

    private static final long SUSPENDED = 3L;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private Workspaces workspaces;

    @Mock
    private IntegrationCatalog tools;

    @Test
    @DisplayName("each connection of an active workspace counts, and one of a suspended workspace does not")
    void shouldCountOnlyConnectionsOfActiveWorkspaces() {
        when(workspaces.active())
                .thenReturn(List.of(WorkspaceSummaryFixtures.team(1L), WorkspaceSummaryFixtures.team(2L)));
        activeAre(refused(1L), refused(2L), refused(SUSPENDED));

        assertThat(gitlab(sampled(), "credential_refused")).isEqualTo(2);
    }

    @Test
    @DisplayName("a connection counts for each of its problems, also for a credential that cannot be read")
    void shouldCountAConnectionForEachOfItsProblems() {
        when(workspaces.active()).thenReturn(List.of(WorkspaceSummaryFixtures.team(1L)));
        activeAre(gitlab(
                1L,
                Instant.EPOCH,
                ConnectionProblemType.CREDENTIAL_REFUSED,
                ConnectionProblemType.WEBHOOK_UNAVAILABLE));

        MeterRegistry meters = sampled();
        assertThat(gitlab(meters, "credential_unreadable")).isEqualTo(1);
        assertThat(gitlab(meters, "credential_refused")).isEqualTo(1);
        assertThat(gitlab(meters, "webhook_unavailable")).isEqualTo(1);
        assertThat(gitlab(meters, "credential_expiring")).isZero();
    }

    @Test
    @DisplayName("each alert on the gauge selects a problem that the gauge has, because another name never fires")
    void shouldRegisterTheProblemThatEachAlertSelects() throws IOException {
        MeterRegistry meters = sampled();
        var selected = Pattern.compile("integration_connection_problems\\{[^}]*problem=\"([^\"]*)\"")
                .matcher(Files.readString(Path.of("../../deploy/chart/hephaestus/files/hephaestus-alerts.yml")))
                .results()
                .map(match -> match.group(1))
                .toList();

        assertThat(selected)
                .isNotEmpty()
                .allSatisfy(problem -> assertThat(meters.find(ConnectionMetricNames.CONNECTION_PROBLEMS)
                                .tag("problem", problem)
                                .gauges())
                        .isNotEmpty());
    }

    private void activeAre(ActiveConnectionRow... rows) {
        when(connections.findActiveRows(anyLong(), anyCollection()))
                .thenAnswer(call -> Stream.of(rows)
                        .filter(row -> row.workspaceId() == call.<Long>getArgument(0))
                        .toList());
    }

    private static ActiveConnectionRow refused(long workspaceId) {
        return gitlab(workspaceId, null, ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    private static ActiveConnectionRow gitlab(
            long workspaceId, @Nullable Instant unreadableSince, ConnectionProblemType... reported) {
        return new ActiveConnectionRow(
                workspaceId,
                IntegrationKind.GITLAB,
                ConnectionState.ACTIVE,
                new GitLabConfig("https://gitlab.com", 42L, null),
                unreadableSince,
                Stream.of(reported)
                        .collect(Collectors.toMap(
                                type -> type, type -> new ReportedProblem(Instant.EPOCH, 1L, Set.of(), true))));
    }

    private MeterRegistry sampled() {
        when(tools.readableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        MeterRegistry meters = new SimpleMeterRegistry();
        var gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
        new ConnectionProblemGauge(
                connections, organization(connections, 1L, 2L, SUSPENDED), workspaces, tools, gauges);
        gauges.sample();
        return meters;
    }

    private static double gitlab(MeterRegistry meters, String problem) {
        return meters.get(ConnectionMetricNames.CONNECTION_PROBLEMS)
                .tags("kind", "gitlab", "problem", problem)
                .gauge()
                .value();
    }
}
