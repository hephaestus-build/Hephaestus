package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles.LateFailingWorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles.ServerStopped;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceProviderResourceCleanup providerRemoval;

    @Autowired
    private LateFailingWorkspacePurgeContributor lastStep;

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

    private enum Stop {
        AFTER_THE_REQUEST,
        BETWEEN_TWO_CONNECTIONS,
        BEFORE_THE_PURGE_COMMITS
    }

    @ParameterizedTest
    @EnumSource
    void shouldFinishADeletionWhoseServerStoppedAtAnyStep(Stop stop) {
        var deleted = connectedWorkspace("stopped-deletion");
        var other = connectedWorkspace("beside-the-deletion");
        long id = deleted.getId();

        switch (stop) {
            case AFTER_THE_REQUEST -> requestDeletion(id, Instant.now());
            case BETWEEN_TWO_CONNECTIONS -> {
                requestDeletion(id, Instant.now());
                var asked = new AtomicInteger();
                assertThatThrownBy(() -> providerRemoval.removeBeforePurge(id, () -> {
                            if (asked.getAndIncrement() == 1) throw new ServerStopped();
                            return true;
                        }))
                        .isInstanceOf(ServerStopped.class);
                assertThat(connectionStates(id)).containsExactlyInAnyOrder("ACTIVE", "DISCONNECTED");
            }
            case BEFORE_THE_PURGE_COMMITS -> {
                var context = WorkspaceContext.fromWorkspace(deleted, Set.of(), null);
                long owner = ownerOf(deleted);
                lastStep.setServerStops(true);
                try {
                    assertThatThrownBy(() -> lifecycle.purgeWorkspace(context, owner))
                            .isInstanceOf(ServerStopped.class);
                } finally {
                    lastStep.setServerStops(false);
                }
                assertThat(connectionStates(id)).containsOnly("DISCONNECTED");
            }
        }
        assertThat(status(id)).isEqualTo("SUSPENDED");
        assertThat(purgesInTheJournal(id)).isZero();

        job.finishStopped(Instant.now().plusSeconds(1));
        job.finishStopped(Instant.now().plusSeconds(1));

        assertThat(status(id)).isEqualTo("PURGED");
        assertThat(connectionStates(id)).containsOnly("DISCONNECTED");
        assertThat(purgesInTheJournal(id)).isOne();
        assertThat(status(other.getId())).isEqualTo("ACTIVE");
        assertThat(connectionStates(other.getId())).containsExactly("ACTIVE", "ACTIVE");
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
        if (deletedAt != null) requestDeletion(id, deletedAt);
        return id;
    }

    private void requestDeletion(long workspace, Instant time) {
        jdbc.update(
                "UPDATE workspace SET status = 'SUSPENDED', deletion_requested_at = ? WHERE id = ?",
                Timestamp.from(time),
                workspace);
    }

    private Workspace connectedWorkspace(String slug) {
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, persistUser(slug + "-owner"));
        connectActivitySource(workspace, ensureGitLabProvider());
        WorkFixtures.connectSlack(workspace.getId());
        return workspace;
    }

    private List<@Nullable String> connectionStates(long workspace) {
        return jdbc.queryForList("SELECT state FROM connection WHERE workspace_id = ?", String.class, workspace);
    }

    private long purgesInTheJournal(long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'WORKSPACE_PURGED' AND refs->>'workspaceId' = ?",
                Long.class,
                Long.toString(workspace)));
    }

    private @Nullable String status(long workspace) {
        return jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspace);
    }
}
