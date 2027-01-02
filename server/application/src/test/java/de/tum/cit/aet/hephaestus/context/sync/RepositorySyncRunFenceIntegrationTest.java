package de.tum.cit.aet.hephaestus.context.sync;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures.connected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentWindow;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncPass;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class RepositorySyncRunFenceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectedProjectRepository projects;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private SyncJobRepository jobs;

    @Autowired
    private SyncRunRepository runs;

    @Autowired
    private SourceWrites writes;

    @Autowired
    private SyncTargetProvider targets;

    @Autowired
    private RecentRepositoryReads recentReads;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceSyncStates states;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private record Running(SyncJob job, UUID hold, ConnectionFencingToken source) {
        void run(Runnable body) {
            OrganizationJobs.workspace(job.getWorkspaceId())
                    .run(() -> SyncRunFence.run(job, source.lifecycleGeneration(), hold, body));
        }
    }

    private Running start(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var job = OrganizationJobs.workspace(connection.getWorkspaceId())
                .call(() -> requests.request(
                        new SyncJobRequest(
                                connection.getWorkspaceId(),
                                connection.getId(),
                                connection.getKind(),
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null))
                .orElseThrow();
        long jobId = Objects.requireNonNull(job.getId());
        UUID hold = UUID.randomUUID();
        fixtureSql
                .transactionsOf(job.getWorkspaceId())
                .executeWithoutResult(status -> assertThat(jobs.markRunning(jobId, hold, job.getWorkspaceId()))
                        .isOne());
        return new Running(job, hold, connection.fencingToken());
    }

    @Test
    void shouldStoreScopeTimesWhileTwoPagesShareTheWorkspace() throws Exception {
        long id = createWorkspace(
                        "shared-times", "Shared times", "shared-org", AccountType.ORG, persistUser("shared-owner"))
                .getId();
        var first = start(new Connection(id, IntegrationKind.GITHUB, new GitHubPatConfig(null)));
        var at = Instant.parse("2026-10-22T08:00:00Z");
        var page = HeldTransaction.holdIn(
                fixtureSql.transactionsOf(id),
                jdbc,
                () -> first.run(writes::checkWithConnection),
                () -> first.run(() ->
                        targets.updateScopeSyncTimestamp(id, first.source(), WorkspaceSyncStates.Part.TEAMS, at)));
        var other = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> first.run(() -> targets.updateScopeSyncTimestamp(
                        id, first.source(), WorkspaceSyncStates.Part.ISSUE_TYPES, at))),
                Thread::startVirtualThread);
        page.commitAfter(other, () -> assertThat(other).isCompleted());
        other.get(20, TimeUnit.SECONDS);

        assertThat(times(id, first.source()).issueTypes()).isEqualTo(at);
        assertThat(clock(id, first.source()).get("teams_synced_at")).isNotNull();
    }

    @Test
    void aLateScopeTimeCannotRestoreSyncStateAfterPurge() {
        long id = createWorkspace(
                        "purged-times", "Purged times", "purged-org", AccountType.ORG, persistUser("purged-owner"))
                .getId();
        var connection = new Connection(id, IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var source = connections.saveAndFlush(connection).fencingToken();
        OrganizationJobs.workspace(id)
                .run(() -> targets.updateScopeSyncTimestamp(
                        id, source, WorkspaceSyncStates.Part.ISSUE_TYPES, Instant.now()));
        assertThat(times(id, source).issueTypes()).isNotNull();
        assertThat(OrganizationJobs.workspace(id).call(() -> lifecycle.purgeAgain(id)))
                .isTrue();

        OrganizationJobs.workspace(id)
                .run(() -> targets.updateScopeSyncTimestamp(
                        id, source, WorkspaceSyncStates.Part.ISSUE_TYPES, Instant.now()));

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("SELECT id FROM workspace_sync_state WHERE workspace_id = ?", Long.class, id))
                .isEmpty();
    }

    private WorkspaceSyncStates.Times times(long workspace, ConnectionFencingToken source) {
        return WorkFixtures.inWorkspace(workspace, () -> states.times(workspace, source));
    }

    private static Map<String, @Nullable Object> clock(long workspaceId, ConnectionFencingToken source) {
        return PostgreSQLTestContainer.ownerJdbc().queryForMap("""
                SELECT teams_synced_at, issue_types_synced_at, issue_dependencies_synced_at, sub_issues_synced_at,
                       repository_selection FROM workspace_sync_state WHERE workspace_id = ? AND connection_id = ?
                """, workspaceId, source.connectionId());
    }

    private long monitor(long workspaceId, ConnectionFencingToken source) {
        return Objects.requireNonNull(
                monitors.saveAndFlush(connectedRepository(workspaceId, source.connectionId(), "sync-org/app", 901L))
                        .getId());
    }

    private long project(long workspaceId, ConnectionFencingToken source) {
        return Objects.requireNonNull(
                projects.saveAndFlush(connected(workspaceId, source.connectionId(), "sync-org/app", 901L))
                        .getId());
    }

    private long target(IntegrationKind kind, long workspaceId, ConnectionFencingToken source) {
        return IntegrationKind.GITHUB.equals(kind) ? monitor(workspaceId, source) : project(workspaceId, source);
    }

    /** The committed row of the repository or project, by the names of its columns. */
    private static Map<String, @Nullable Object> stored(IntegrationKind kind, long target) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForMap(
                        "SELECT * FROM "
                                + (IntegrationKind.GITHUB.equals(kind)
                                        ? "github.connected_repository"
                                        : "gitlab.connected_project")
                                + " WHERE id = ?",
                        target);
    }

    @Test
    void shouldKeepJobsOnTheirOwnServerWhenTheGroupProjectAndPathMatch() {
        long id = createWorkspace("twin-sources", "Two servers", "sync-org", AccountType.ORG, persistUser("twin-owner"))
                .getId();
        var left = new Connection(id, IntegrationKind.GITLAB, new GitLabConfig("https://left.example.test", 81L, null));
        var right =
                new Connection(id, IntegrationKind.GITLAB, new GitLabConfig("https://right.example.test", 81L, null));
        var root = new Connection.Root(81L, AccountType.ORG, "sync-org", null);
        ConnectionFixtures.confirmRoot(left, root);
        ConnectionFixtures.confirmRoot(right, root);
        var first = start(left);
        var second = start(right);
        long firstMonitor = project(id, first.source());
        long secondMonitor = project(id, second.source());
        var at = Instant.parse("2026-10-22T08:00:00Z");
        assertThat(WorkFixtures.inWorkspace(id, () -> targets.getSyncSession(id, IntegrationKind.GITLAB)))
                .isEmpty();

        first.run(() -> {
            assertThat(targets.beginListing(id, IntegrationKind.GITLAB)).isEqualTo(first.source());
            var session = targets.getSyncSession(id, IntegrationKind.GITLAB).orElseThrow();
            assertThat(session.connectionId()).isEqualTo(left.getId());
            assertThat(session.syncTargets()).extracting(SyncTarget::id).containsExactly(firstMonitor);
            targets.updateScopeSyncTimestamp(id, first.source(), WorkspaceSyncStates.Part.TEAMS, at);
            targets.updateBackfillState(firstMonitor, SyncCursorKind.ISSUE, 45, 28, at);
            ended(() -> targets.updateBackfillState(secondMonitor, SyncCursorKind.ISSUE, 100, 40, at));
            ended(() -> targets.updateSyncError(secondMonitor, SyncPass.HISTORICAL_BACKFILL, "wrong"));
            ended(() -> targets.removeSyncTarget(secondMonitor));
        });
        second.run(() -> {
            assertThat(targets.getSyncTargetsForScope(id, IntegrationKind.GITLAB))
                    .extracting(SyncTarget::id)
                    .containsExactly(secondMonitor);
            targets.updateScopeSyncTimestamp(id, second.source(), WorkspaceSyncStates.Part.ISSUE_TYPES, at);
        });
        assertThat(clock(id, first.source()).get("issue_types_synced_at")).isNull();
        assertThat(clock(id, second.source()).get("teams_synced_at")).isNull();
        assertThat(projects.findById(firstMonitor).orElseThrow().getIssueBackfillCheckpoint())
                .isEqualTo(28);
        assertThat(projects.findById(secondMonitor).orElseThrow().getIssueBackfillCheckpoint())
                .isNull();
    }

    private boolean awaitsSync(long team) {
        return Boolean.TRUE.equals(
                fixtureSql.read(rows -> rows.queryForObject("SELECT github.team_awaits_sync(?)", Boolean.class, team)));
    }

    /** A team that the workspace hid, and whose organization is missing. */
    private long teamWithoutOrganization(long workspace, long server, Instant since) {
        long team = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.team (native_id, server_id, organization_missing_since) VALUES (9816, ?, ?) RETURNING id
                """, Long.class, server, Timestamp.from(since)));
        jdbc.update(
                "INSERT INTO github.workspace_team (workspace_id, team_id, hidden) VALUES (?, ?, true)",
                workspace,
                team);
        return team;
    }

    @Test
    void shouldKeepPeerClocksCursorsAndRetentionWhenAJobLosesItsSource() {
        var owner = persistUser("clock-owner");
        var workspace = createWorkspace("clock-origin", "Clock origin", "sync-org", AccountType.ORG, owner);
        long id = workspace.getId();
        long otherId = createWorkspace("clock-other", "Clock other", "sync-org", AccountType.ORG, owner)
                .getId();
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        var at = Instant.parse("2026-10-22T08:00:00Z");
        var original = new Connection(id, IntegrationKind.GITHUB, new GitHubAppConfig(9816734L, null));
        var old = start(original);
        long oldTarget = monitor(id, old.source());
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.SELECTED);
        old.run(() -> targets.updateScopeSyncTimestamp(id, old.source(), WorkspaceSyncStates.Part.TEAMS, at));
        var before = clock(id, old.source());

        // Leave the job RUNNING to test the source guard independently of cancellation.
        ConnectionFixtures.reachState(original, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(original);
        var peer = start(new Connection(id, IntegrationKind.GITHUB, new GitHubPatConfig(null)));
        var other = start(new Connection(otherId, IntegrationKind.GITHUB, new GitHubPatConfig(null)));
        long peerTarget = monitor(id, peer.source());
        long otherTarget = monitor(otherId, other.source());
        long team = teamWithoutOrganization(id, provider, at.minusSeconds(1));
        assertThat(awaitsSync(team)).isTrue();
        peer.run(() -> {
            assertThat(targets.findSyncTargetById(oldTarget)).isEmpty();
            ended(() -> targets.updateRecentWindow(oldTarget, SyncCursorKind.ISSUE, new RecentWindow("wrong", at)));
            // The run cannot see a monitor of the other workspace, so it changes nothing there. See the end.
            targets.updateSyncTimestamp(otherTarget, SyncType.ISSUES, at);
            ended(() -> targets.updateScopeSyncTimestamp(otherId, other.source(), WorkspaceSyncStates.Part.TEAMS, at));
            targets.updateScopeSyncTimestamp(id, peer.source(), WorkspaceSyncStates.Part.ISSUE_TYPES, at);
            targets.updateSyncCursor(peerTarget, SyncCursorKind.ISSUE, "peer");
        });
        other.run(() ->
                targets.updateScopeSyncTimestamp(otherId, other.source(), WorkspaceSyncStates.Part.SUB_ISSUES, at));
        var peerBefore = clock(id, peer.source());
        var otherBefore = clock(otherId, other.source());
        old.run(() -> {
            ended(() -> targets.getSyncMetadata(id, old.source()));
            ended(() -> targets.beginListing(id, IntegrationKind.GITHUB));
            ended(() -> targets.updateScopeSyncTimestamp(
                    id, old.source(), WorkspaceSyncStates.Part.TEAMS, at.plusSeconds(5)));
            ended(() -> targets.updateScopeSyncTimestamp(
                    id, peer.source(), WorkspaceSyncStates.Part.TEAMS, at.plusSeconds(5)));
            ended(() -> targets.updateScopeSyncTimestamp(
                    otherId, other.source(), WorkspaceSyncStates.Part.ISSUE_TYPES, at));
            ended(() -> targets.updateSyncCursor(peerTarget, SyncCursorKind.ISSUE, "stale"));
        });
        assertThat(clock(id, old.source())).isEqualTo(before);
        assertThat(clock(id, peer.source())).isEqualTo(peerBefore);
        assertThat(clock(otherId, other.source())).isEqualTo(otherBefore);
        assertThat(awaitsSync(team)).isTrue();
        assertThat(times(id, peer.source())).isEqualTo(new WorkspaceSyncStates.Times(at, null, null));
        assertThat(times(otherId, other.source())).isEqualTo(new WorkspaceSyncStates.Times(null, null, at));
        assertThat(monitors.findById(oldTarget).orElseThrow().getIssueRecentCursor())
                .isNull();
        assertThat(monitors.findById(peerTarget).orElseThrow().getIssueSyncCursor())
                .isEqualTo("peer");
        assertThat(monitors.findById(otherTarget).orElseThrow().getIssuesSyncedAt())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldRefuseTheOriginalRunAfterTheSameConnectionReturns(IntegrationKind kind) {
        long id = createWorkspace(
                        "clock-return", "Clock return", "sync-org", AccountType.ORG, persistUser("clock-return-owner"))
                .getId();
        var connection = new Connection(
                id,
                kind,
                IntegrationKind.GITHUB.equals(kind)
                        ? new GitHubPatConfig(null)
                        : new GitLabConfig("https://clock.example.test", 81L, null));
        var run = start(connection);
        var at = Instant.parse("2026-10-22T08:00:00Z");
        long target = target(kind, id, run.source());
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var current = connections.saveAndFlush(connection).fencingToken();
        assertThat(current.lifecycleGeneration()).isGreaterThan(run.source().lifecycleGeneration());
        ended(() -> OrganizationJobs.workspace(id)
                .run(() -> targets.updateScopeSyncTimestamp(id, run.source(), WorkspaceSyncStates.Part.TEAMS, at)));
        run.run(() -> {
            ended(() -> writes.begin(id, kind));
            ended(() -> targets.getSyncMetadata(id, current));
            ended(() -> targets.updateScopeSyncTimestamp(id, current, WorkspaceSyncStates.Part.TEAMS, at));
            ended(() -> targets.updateSyncTimestamp(target, SyncType.ISSUES, at));
            ended(() -> targets.updateSyncCursor(target, SyncCursorKind.ISSUE, "stale"));
        });
        var stored = stored(kind, target);
        assertThat(stored.get("issues_synced_at")).isNull();
        assertThat(stored.get("issue_sync_cursor")).isNull();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT id FROM workspace_sync_state WHERE workspace_id = ? AND teams_synced_at IS NOT NULL",
                                Long.class,
                                id))
                .isEmpty();
    }

    private static void ended(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(ConnectionEndedException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void lostRunCannotStoreAPageOrItsProgressOnAStillActiveConnection(IntegrationKind kind) {
        long workspaceId = createWorkspace(
                        "sync-fence", "Sync fence", "sync-org", AccountType.ORG, persistUser("sync-owner"))
                .getId();
        var connection = new Connection(
                workspaceId,
                kind,
                IntegrationKind.GITHUB.equals(kind)
                        ? new GitHubPatConfig(null)
                        : new GitLabConfig("https://gitlab.com", 42L, null));
        var running = start(connection);
        var job = running.job();
        var hold = running.hold();
        long jobId = Objects.requireNonNull(job.getId());
        long targetId = target(kind, workspaceId, running.source());
        var rename = rename(kind, targetId);
        var grant = WorkFixtures.inWorkspace(workspaceId, () -> writes.begin(workspaceId, kind));
        running.run(() -> writes.write(grant, () -> {
            targets.updateSyncCursor(targetId, SyncCursorKind.ISSUE, "saved");
            return null;
        }));
        fixtureSql
                .transactionsOf(workspaceId)
                .executeWithoutResult(status ->
                        assertThat(runs.release(jobId, hold, workspaceId)).isOne());

        running.run(() -> {
            refused(() -> writes.write(grant, rename));
            refused(() -> writes.writeLocal(rename));
            refused(() ->
                    writes.writeSettings(grant, () -> assertThat(rename.get()).isNotNull()));
            refuseProgress(workspaceId, targetId, running.source());
        });

        var stored = stored(kind, targetId);
        assertThat(stored.get(IntegrationKind.GITHUB.equals(kind) ? "name_with_owner" : "path_with_namespace"))
                .isEqualTo("sync-org/app");
        assertThat(stored.get("issue_sync_cursor")).isEqualTo("saved");
        assertThat(stored.get("issue_recent_cursor")).isNull();
        assertThat(stored.get("issues_synced_at")).isNull();
        assertThat(stored.get("recent_sync_error")).isNull();
        assertThat(stored.get("backfill_last_run_at")).isNull();
    }

    /** The write that a lost run would make to the row it read. */
    private Supplier<Object> rename(IntegrationKind kind, long target) {
        if (IntegrationKind.GITHUB.equals(kind)) {
            var read = monitors.findById(target).orElseThrow();
            read.setNameWithOwner("sync-org/stale");
            return () -> monitors.saveAndFlush(read);
        }
        var read = projects.findById(target).orElseThrow();
        read.setPathWithNamespace("sync-org/stale");
        return () -> projects.saveAndFlush(read);
    }

    private void refuseProgress(long workspaceId, long targetId, ConnectionFencingToken source) {
        var now = Instant.now();
        var read = new ReadersRead(workspaceId, targetId, 901L, 1L, 0L, now, null);
        refused(() -> recentReads.finishRecentRead(targetId, now, "stale"));
        refused(() -> targets.updateSyncTimestamp(targetId, SyncType.ISSUES, now));
        refused(() -> targets.updateSyncError(targetId, SyncPass.RECENT, "stale"));
        refused(() -> targets.updateSyncCursor(targetId, SyncCursorKind.ISSUE, "stale"));
        refused(() -> targets.updateRecentWindow(targetId, SyncCursorKind.ISSUE, new RecentWindow("stale", now)));
        refused(() -> targets.updateScopeSyncTimestamp(workspaceId, source, WorkspaceSyncStates.Part.TEAMS, now));
        refused(() -> targets.updateScopeSyncTimestamp(workspaceId, source, WorkspaceSyncStates.Part.ISSUE_TYPES, now));
        refused(() -> targets.updateBackfillState(targetId, SyncCursorKind.ISSUE, 4, 3, now));
        refused(() -> targets.updateBackfillState(targetId, SyncCursorKind.PULL_REQUEST, 4, 3, now));
        refused(() -> targets.restartCompletedBackfill(workspaceId, targetId, 3, 1L, true));
        refused(() -> targets.reconcileSyncTargetIdentity(targetId, 901L, "sync-org/new"));
        refused(() -> targets.reconcileSyncTargetsForRepository(1L, 901L, "sync-org/new"));
        refused(() -> targets.retryUnavailableRepository(workspaceId, targetId));
        refused(() -> targets.deferUnavailableRepository(workspaceId, targetId));
        refused(() -> targets.recheckUnavailableRepositories(workspaceId));
        refused(() -> targets.recordRepositoryLoss(read));
        refused(() -> targets.recordRepositoryReaders(read, new ReaderListing.NotListable()));
        refused(() -> targets.removeSyncTarget(targetId));
    }

    private static void refused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(SyncRunLostException.class);
    }
}
