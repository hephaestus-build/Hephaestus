package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The deletions that an owner asked for and that stopped with their server, as the database holds them. */
class WorkspaceDeletionJobIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final Instant TIME = Instant.parse("2026-12-20T10:00:00Z");

    @Autowired
    private WorkspaceDeletionJob job;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldEraseOnlyTheWorkspacesWhoseDeletionStopped() {
        long stopped = workspace(TIME.minusSeconds(1));
        long running = workspace(TIME.plusSeconds(1));
        long kept = workspace(null);

        job.finishStopped(TIME);

        assertThat(status(stopped)).isEqualTo("PURGED");
        assertThat(status(running)).isEqualTo("SUSPENDED");
        assertThat(status(kept)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                        "SELECT deletion_requested_at FROM workspace WHERE id = ?", Timestamp.class, stopped))
                .isNull();
    }

    @UnboundEntryPoint
    @Test
    void shouldMeasureADeletionThatWaits() {
        workspace(Instant.now().minus(Duration.ofDays(3)));
        var registry = new SimpleMeterRegistry();
        var gauges = GaugeFixtures.stored(registry);
        new WorkspaceErasureOverdueMeter(workspaces, gauges, GaugeFixtures.organizations(fixtureSql.first()));

        gauges.sample();

        assertThat(registry.get("workspace.erasure.overdue.seconds").gauge().value())
                .isGreaterThanOrEqualTo((double) Duration.ofDays(3).toSeconds());
    }

    private long workspace(@Nullable Instant deletedAt) {
        long id = Objects.requireNonNull(fixtureSql
                .asCaller(workspaces)
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                        "deletion-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());
        if (deletedAt != null) {
            jdbc.update(
                    "UPDATE workspace SET status = 'SUSPENDED', deletion_requested_at = ? WHERE id = ?",
                    Timestamp.from(deletedAt),
                    id);
        }
        return id;
    }

    private @Nullable String status(long workspace) {
        return jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspace);
    }
}
