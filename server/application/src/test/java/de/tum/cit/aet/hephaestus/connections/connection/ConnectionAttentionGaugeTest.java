package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.ActiveConnectionRow;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;

class ConnectionAttentionGaugeTest extends BaseUnitTest {

    private static final long SUSPENDED = 3L;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ActiveWorkspaceIds workspaces;

    @Test
    @DisplayName("a failed read keeps the last count, and no count is known before the first read")
    void shouldKeepTheLastCountWhenAReadFails() {
        MeterRegistry meters = new SimpleMeterRegistry();
        MutableClock clock = MutableClock.atFixedInstant();
        new ConnectionAttentionGauge(connections, workspaces, meters, clock);
        when(workspaces.activeWorkspaceIds()).thenReturn(List.of(1L, 2L));
        when(connections.findActiveRows())
                .thenThrow(new DataAccessResourceFailureException("synthetic"))
                .thenReturn(List.of(refused(1L), refused(2L), refused(SUSPENDED)))
                .thenThrow(new DataAccessResourceFailureException("synthetic"))
                .thenReturn(List.of());

        assertThat(refused(meters)).isNaN();
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isEqualTo(2);
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isEqualTo(2);
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isZero();
    }

    @Test
    @DisplayName("one failed read serves every series of a scrape")
    void shouldReadOnceForEachScrapeWhenTheReadFails() {
        MeterRegistry meters = new SimpleMeterRegistry();
        new ConnectionAttentionGauge(connections, workspaces, meters, MutableClock.atFixedInstant());
        when(connections.findActiveRows()).thenThrow(new DataAccessResourceFailureException("synthetic"));

        assertThat(meters.get(ConnectionMetrics.CONNECTION_ATTENTION).gauges())
                .hasSizeGreaterThan(1)
                .allSatisfy(series -> assertThat(series.value()).isNaN());

        verify(connections).findActiveRows();
    }

    @Test
    @DisplayName("a connection counts for each of its problems, also for a credential that cannot be read")
    void shouldCountAConnectionForEachOfItsProblems() {
        MeterRegistry meters = new SimpleMeterRegistry();
        new ConnectionAttentionGauge(connections, workspaces, meters, MutableClock.atFixedInstant());
        when(workspaces.activeWorkspaceIds()).thenReturn(List.of(1L));
        when(connections.findActiveRows())
                .thenReturn(List.of(gitlab(
                        1L,
                        Instant.EPOCH,
                        ConnectionProblemType.CREDENTIAL_REFUSED,
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE)));

        assertThat(gitlab(meters, "credential_unreadable")).isEqualTo(1);
        assertThat(gitlab(meters, "credential_refused")).isEqualTo(1);
        assertThat(gitlab(meters, "webhook_unavailable")).isEqualTo(1);
        assertThat(gitlab(meters, "credential_expiring")).isZero();
    }

    @Test
    @DisplayName("each alert on the gauge selects a problem that the gauge has, because another name never fires")
    void shouldRegisterTheProblemThatEachAlertSelects() throws IOException {
        MeterRegistry meters = new SimpleMeterRegistry();
        new ConnectionAttentionGauge(connections, workspaces, meters, MutableClock.atFixedInstant());
        var selected = Pattern.compile("integration_connection_attention\\{[^}]*problem=\"([^\"]*)\"")
                .matcher(Files.readString(Path.of("../../deploy/chart/hephaestus/files/hephaestus-alerts.yml")))
                .results()
                .map(match -> match.group(1))
                .toList();

        assertThat(selected)
                .isNotEmpty()
                .allSatisfy(problem -> assertThat(meters.find(ConnectionMetrics.CONNECTION_ATTENTION)
                                .tag("problem", problem)
                                .gauges())
                        .isNotEmpty());
    }

    private static ActiveConnectionRow refused(long workspaceId) {
        return gitlab(workspaceId, null, ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    private static ActiveConnectionRow gitlab(
            long workspaceId, @Nullable Instant unreadableSince, ConnectionProblemType... reported) {
        return new ActiveConnectionRow(
                workspaceId,
                IntegrationKind.GITLAB,
                IntegrationState.ACTIVE,
                new GitLabConfig("https://gitlab.com", 42L, null),
                unreadableSince,
                Stream.of(reported)
                        .collect(Collectors.toMap(type -> type, type -> new ReportedProblem(Instant.EPOCH, 1L))));
    }

    private static double refused(MeterRegistry meters) {
        return gitlab(meters, "credential_refused");
    }

    private static double gitlab(MeterRegistry meters, String problem) {
        return meters.get(ConnectionMetrics.CONNECTION_ATTENTION)
                .tags("kind", "gitlab", "problem", problem)
                .gauge()
                .value();
    }
}
