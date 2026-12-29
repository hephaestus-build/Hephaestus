package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class RepositorySyncRunFenceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private SyncJobRepository jobs;

    @Autowired
    private SyncRunRepository runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SourceWrites writes;

    @Autowired
    private SyncTargetProvider targets;

    @Autowired
    private RecentRepositoryReads recentReads;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceSyncStates states;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private record Running(SyncJob job, UUID hold) {
        void run(Runnable body) {
            SyncRunFence.run(job, hold, body);
        }
    }

    private Running start(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var job = requests.request(
                        new SyncJobRequest(
                                connection.getWorkspaceId(),
                                connection.getId(),
                                connection.getKind(),
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null)
                .orElseThrow();
        long jobId = Objects.requireNonNull(job.getId());
        UUID hold = UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> assertThat(jobs.markRunning(jobId, hold)).isOne());
        return new Running(job, hold);
    }

    @Test
    void twoRunsCanStoreScopeTimesWhileBothShareTheWorkspace() throws Exception {
        long id = createWorkspace(
                        "shared-times", "Shared times", "shared-org", AccountType.ORG, persistUser("shared-owner"))
                .getId();
        var first = start(new Connection(id, IntegrationKind.GITHUB, new GitHubPatConfig(null)));
        // A workspace can have only one active SCM connection. Exercise the shared lock with another tool's job.
        var second = start(new Connection(
                id, IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", "team-2")));
        var at = Instant.parse("2026-10-22T08:00:00Z");
        var page = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> first.run(writes::checkWithConnection),
                () -> first.run(() -> targets.updateTeamsSyncTimestamp(id, at)));
        var other = CompletableFuture.runAsync(
                () -> second.run(() -> targets.updateScopeSyncTimestamp(id, SyncType.ISSUE_TYPES, at)),
                Thread::startVirtualThread);
        page.commitAfter(other, () -> assertThat(other).isCompleted());
        other.get(20, TimeUnit.SECONDS);

        assertThat(states.times(id).issueTypes()).isEqualTo(at);
        assertThat(states.anyAwaitsTeamSync(List.of(id), at.minusMillis(1))).isFalse();
    }

    @Test
    void aLateScopeTimeCannotRestoreSyncStateAfterPurge() {
        long id = createWorkspace(
                        "purged-times", "Purged times", "purged-org", AccountType.ORG, persistUser("purged-owner"))
                .getId();
        targets.updateScopeSyncTimestamp(id, SyncType.ISSUE_TYPES, Instant.now());
        assertThat(states.times(id).issueTypes()).isNotNull();
        assertThat(lifecycle.purgeAgain(id)).isTrue();

        targets.updateScopeSyncTimestamp(id, SyncType.ISSUE_TYPES, Instant.now());

        assertThat(states.times(id)).isEqualTo(WorkspaceSyncStates.Times.NEVER);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void lostRunCannotStoreAPageOrItsProgressOnAStillActiveConnection(IntegrationKind kind) {
        long workspaceId = createWorkspace(
                        "sync-fence", "Sync fence", "sync-org", AccountType.ORG, persistUser("sync-owner"))
                .getId();
        var connection = new Connection(
                workspaceId,
                kind,
                kind == IntegrationKind.GITHUB
                        ? new GitHubPatConfig(null)
                        : new GitLabConfig("https://gitlab.com", 42L, null));
        var running = start(connection);
        var job = running.job();
        var hold = running.hold();
        long jobId = Objects.requireNonNull(job.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspaceId);
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspaceId));
        monitor.setNativeId(901L);
        monitor.setNameWithOwner("sync-org/app");
        long targetId = Objects.requireNonNull(monitors.saveAndFlush(monitor).getId());
        var grant = writes.begin(workspaceId, kind);
        SyncRunFence.run(
                job,
                hold,
                () -> writes.write(grant, () -> {
                    targets.updateSyncCursor(targetId, SyncCursorKind.ISSUE, "saved");
                    return null;
                }));
        transactions.executeWithoutResult(
                status -> assertThat(runs.release(jobId, hold)).isOne());

        SyncRunFence.run(job, hold, () -> {
            monitor.setNameWithOwner("sync-org/stale");
            refused(() -> writes.write(grant, () -> monitors.saveAndFlush(monitor)));
            refused(() -> writes.writeLocal(() -> monitors.saveAndFlush(monitor)));
            refused(() -> writes.writeSettings(grant, () -> monitors.saveAndFlush(monitor)));
            refuseProgress(workspaceId, targetId);
        });

        var stored = monitors.findById(targetId).orElseThrow();
        assertThat(stored.getNameWithOwner()).isEqualTo("sync-org/app");
        assertThat(stored.getIssueSyncCursor()).isEqualTo("saved");
        assertThat(stored.getIssueRecentCursor()).isNull();
        assertThat(stored.getIssuesSyncedAt()).isNull();
        assertThat(stored.getRecentSyncError()).isNull();
        assertThat(stored.getBackfillLastRunAt()).isNull();
    }

    private void refuseProgress(long workspaceId, long targetId) {
        var now = Instant.now();
        var read = new ReadersRead(workspaceId, targetId, 901L, 1L, 0L, now, null);
        refused(() -> recentReads.finishRecentRead(targetId, now, "stale"));
        refused(() -> targets.updateSyncTimestamp(targetId, SyncType.ISSUES, now));
        refused(() -> targets.updateSyncError(targetId, SyncPass.RECENT, "stale"));
        refused(() -> targets.updateSyncCursor(targetId, SyncCursorKind.ISSUE, "stale"));
        refused(() -> targets.updateRecentWindow(targetId, SyncCursorKind.ISSUE, new RecentWindow("stale", now)));
        refused(() -> targets.updateTeamsSyncTimestamp(workspaceId, now));
        refused(() -> targets.updateScopeSyncTimestamp(workspaceId, SyncType.ISSUE_TYPES, now));
        refused(() -> targets.updateIssueBackfillState(targetId, 4, 3, now));
        refused(() -> targets.updatePullRequestBackfillState(targetId, 4, 3, now));
        refused(() -> targets.restartCompletedBackfill(workspaceId, targetId, 3, 1L, true));
        refused(() -> targets.reconcileSyncTargetIdentity(targetId, 901L, "sync-org/new"));
        refused(() -> targets.reconcileSyncTargetsForRepository(1L, 901L, "sync-org/new"));
        refused(() -> targets.retryUnavailableRepository(workspaceId, targetId));
        refused(() -> targets.deferUnavailableRepository(workspaceId, targetId));
        refused(() -> targets.recheckUnavailableRepositories(workspaceId));
        refused(() -> targets.recordRepositoryLoss(read));
        refused(() -> targets.recordRepositoryReaders(read, new ReaderListing.NotListable()));
        refused(() -> targets.mergeSyncTarget(targetId, targetId + 1));
        refused(() -> targets.removeSyncTarget(targetId));
    }

    private static void refused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(SyncRunLostException.class);
    }
}
