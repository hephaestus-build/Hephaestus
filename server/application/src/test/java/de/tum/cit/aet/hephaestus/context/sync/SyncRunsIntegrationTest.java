package de.tum.cit.aet.hephaestus.context.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.sync.metrics.SyncMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Two servers on one database. A {@link Server} runs its jobs on the thread that asks for them. */
class SyncRunsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String FULL = "whole connection";
    private static final String WAITING = "waiting sources";
    private static final int PATIENCE_SECONDS = 20;

    @Autowired
    private SyncJobRepository jobRows;

    @Autowired
    private SyncRunRepository rows;

    @Autowired
    private SyncRunFence fence;

    @Autowired
    private SyncConnections connections;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OrganizationJobAspect organizationJobs;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Workspace workspace;
    private Connection connection;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace("sync-runs", "Sync runs", "sync-runs-org", AccountType.ORG, persistUser("owner"));
        connection = connectOutline(workspace, "team-1");
    }

    private Connection connectOutline(Workspace owner, String team) {
        var created = new Connection(
                owner.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", team));
        ConnectionFixtures.reachState(created, ConnectionState.ACTIVE);
        created = fixtureSql.asCaller(connectionRepository).saveAndFlush(created);
        // The fixture connects long ago, so the first read would be due by the schedule.
        fixtureRows.update("UPDATE connection SET activated_at = now() WHERE id = ?", created.getId());
        return created;
    }

    private final class Server {
        final List<String> reads = new ArrayList<>();
        final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        final StoredGauges gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        final SyncJobService jobs = new SyncJobService(jobRows, rows, connections, requests, transactions);
        final SyncRuns runs;
        boolean sourcesWait;
        boolean busy;

        Server(Consumer<SyncExecutionHandle> body) {
            this(body, requests, null);
        }

        Server(Consumer<SyncExecutionHandle> body, SyncRequests admission) {
            this(body, admission, null);
        }

        Server(Consumer<SyncExecutionHandle> body, @Nullable Consumer<SyncExecutionHandle> github) {
            this(body, requests, github);
        }

        Server(
                Consumer<SyncExecutionHandle> body,
                SyncRequests admission,
                @Nullable Consumer<SyncExecutionHandle> github) {
            Map<IntegrationKind, IntegrationSync<?, ?>> runners = new HashMap<>();
            runners.put(IntegrationKind.OUTLINE, new Runner(this, body));
            if (github != null) runners.put(IntegrationKind.GITHUB, new Runner(this, github));
            var executor = new TaskExecutorAdapter(task -> {
                if (busy) throw new TaskRejectedException("busy");
                task.run();
            });
            var target = new SyncRuns(
                    jobs,
                    rows,
                    jobRows,
                    connections,
                    admission,
                    transactions,
                    executor,
                    SyncTestSchedules.of(connections, runners));
            target.registerWaiting(gauges);
            var scheduled = new AspectJProxyFactory(target);
            scheduled.setProxyTargetClass(true);
            scheduled.addAspect(organizationJobs);
            // The tick selects its organizations itself. A request comes from a caller that has one.
            runs = fixtureSql.asCaller(scheduled.<SyncRuns>getProxy());
        }

        double oldestWaitingSeconds(IntegrationKind kind) {
            gauges.sample();
            return meters.get(SyncMetrics.INTEGRATION_SYNC_OLDEST_WAITING_SECONDS)
                    .tag("kind", kind.name())
                    .gauge()
                    .value();
        }
    }

    private record Runner(Server server, Consumer<SyncExecutionHandle> body) implements IntegrationSync<Void, Void> {
        @Override
        public String schedule() {
            return "0 0 3 * * *";
        }

        @Override
        public boolean sourcesWait(Receiver receiver) {
            return server.sourcesWait;
        }

        @Override
        public void sync(SyncRun<Void, Void> run) {
            server.reads.add(run.pass() == SyncRun.Pass.WAITING ? WAITING : FULL);
            body.accept(run.handle());
        }
    }

    private Server server() {
        return new Server(handle -> {});
    }

    private SyncJobRequest request(SyncJobTrigger trigger) {
        return new SyncJobRequest(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.OUTLINE,
                SyncJobType.RECONCILIATION,
                trigger,
                null);
    }

    /** What a runner does with one page. */
    private void storePage() {
        fixtureSql.asCaller(transactions).executeWithoutResult(status -> fence.check());
    }

    private static void endWhenStopped(SyncExecutionHandle handle) {
        if (handle.isCancellationRequested()) handle.reportCancelled();
    }

    private SyncJob onlyJob() {
        assertThat(jobs()).hasSize(1);
        return jobs().getFirst();
    }

    private List<SyncJob> jobs() {
        return fixtureSql
                .asCaller(jobRows)
                .findByConnectionIdAndWorkspaceId(connection.getId(), workspace.getId(), Pageable.unpaged())
                .stream()
                .sorted((a, b) -> Objects.requireNonNull(a.getId()).compareTo(Objects.requireNonNull(b.getId())))
                .toList();
    }

    /** A job as the row of a server that no longer beats. */
    private long lostJob(int lost, boolean cancelRequested) {
        SyncJob job = fixtureSql
                .asCaller(requests)
                .request(request(SyncJobTrigger.MANUAL), null)
                .orElseThrow();
        long id = Objects.requireNonNull(job.getId());
        fixtureSql
                .asCaller(transactions)
                .executeWithoutResult(
                        status -> assertThat(jobRows.markRunning(id, UUID.randomUUID(), workspace.getId()))
                                .isOne());
        fixtureRows.update(
                "UPDATE sync_job SET lost = ?, cancel_requested = ? WHERE id = ?", lost, cancelRequested, id);
        missHeartbeats();
        return id;
    }

    private void missHeartbeats() {
        fixtureRows.update(
                "UPDATE sync_job SET heartbeat_at = now() - interval '4 minutes' WHERE workspace_id = ?",
                workspace.getId());
    }

    private void finishedAgo(String interval) {
        fixtureRows.update(
                "UPDATE sync_job SET created_at = now() - ?::interval, finished_at = now() - ?::interval WHERE workspace_id = ?",
                interval,
                interval,
                workspace.getId());
    }

    @Test
    void shouldRunOutlineWhileTwoGitHubJobsHoldTheirPlacesAndTheThirdWaits() {
        var first = githubRequest(1);
        var second = githubRequest(2);
        var third = githubRequest(3);
        requests.request(first, null);
        requests.request(second, null);

        // The inline executor enters the second job before the first can return. Take the snapshot inside Outline,
        // while both GitHub jobs still hold their claims.
        List<SyncJobStatus> duringOutline = new ArrayList<>();
        var server = new Server[1];
        // Another caller asks for it. The thread of a job keeps the workspace of that job.
        Runnable askOutline =
                OrganizationJobs.capture(() -> server[0].runs.request(request(SyncJobTrigger.MANUAL), null));
        server[0] = new Server(
                handle -> {
                    duringOutline.add(statusOf(first));
                    duringOutline.add(statusOf(second));
                    duringOutline.add(statusOf(third));
                },
                handle -> {
                    if (duringOutline.isEmpty())
                        CompletableFuture.runAsync(askOutline, Thread::startVirtualThread)
                                .join();
                });

        server[0].runs.request(third, null);

        assertThat(duringOutline).containsExactly(SyncJobStatus.RUNNING, SyncJobStatus.RUNNING, SyncJobStatus.PENDING);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(statusOf(third)).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    private SyncJobRequest githubRequest(int index) {
        String name = "sync-github-" + index;
        var owner = persistUser(name);
        var scope = createWorkspace(name, name, name, AccountType.ORG, owner);
        var github = new Connection(scope.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(200L + index, null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        github = fixtureSql.asCaller(connectionRepository).saveAndFlush(github);
        return new SyncJobRequest(
                scope.getId(),
                github.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
    }

    private SyncJobStatus statusOf(SyncJobRequest request) {
        return fixtureSql
                .asCaller(jobRows)
                .findByConnectionIdAndWorkspaceId(request.connectionId(), request.workspaceId(), Pageable.unpaged())
                .getContent()
                .getFirst()
                .getStatus();
    }

    @UnboundEntryPoint
    @Test
    void shouldContinueTheJobOfAStoppedServerInTheSameRow() {
        var stopped = new Server[1];
        stopped[0] = new Server(handle -> {
            storePage();
            stopped[0].jobs.stop();
            endWhenStopped(handle);
        });
        stopped[0].runs.request(request(SyncJobTrigger.MANUAL), null);

        SyncJob waiting = onlyJob();
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(waiting.getHeldBy()).isNull();
        assertThat(waiting.getStartedAt()).isNotNull();

        List<@Nullable Instant> starts = new ArrayList<>();
        var next = new Server(handle -> {
            storePage();
            starts.add(handle.startedAt());
        });
        next.runs.tick();

        assertThat(next.reads).containsExactly(FULL);
        SyncJob ended = onlyJob();
        assertThat(ended.getId()).isEqualTo(waiting.getId());
        assertThat(ended.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(ended.getStartedAt()).isEqualTo(waiting.getStartedAt());
        assertThat(starts).containsExactly(waiting.getStartedAt());
        assertThat(ended.getLost()).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldRefuseEachWriteOfAServerThatLostItsJob() throws Exception {
        var paused = new CompletableFuture<SyncExecutionHandle>();
        var awake = new CompletableFuture<Void>();
        var refused = new CompletableFuture<@Nullable Throwable>();
        var lost = new Server(handle -> {
            storePage();
            paused.complete(handle);
            awake.join();
            handle.progress(7, 9, SyncProgress.of(SyncPhase.ISSUES, "late"));
            try {
                storePage();
                refused.complete(null);
            } catch (RuntimeException e) {
                refused.complete(e);
                throw e;
            }
        });
        var body = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> lost.runs.request(request(SyncJobTrigger.MANUAL), null)),
                Thread::startVirtualThread);
        paused.get(PATIENCE_SECONDS, TimeUnit.SECONDS);
        missHeartbeats();

        var next = new Server(handle -> {
            storePage();
            awake.complete(null);
            body.join();
            SyncJob running = onlyJob();
            assertThat(running.getStatus()).isEqualTo(SyncJobStatus.RUNNING);
            assertThat(running.getItemsProcessed()).isNull();
            storePage();
        });
        next.runs.tick();

        assertThat(refused.get(PATIENCE_SECONDS, TimeUnit.SECONDS)).isInstanceOf(SyncRunLostException.class);
        SyncJob ended = onlyJob();
        assertThat(ended.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(ended.getLost()).isOne();
    }

    @UnboundEntryPoint
    @Test
    void shouldNotTakeAJobWhileItsServerStoresAPage() throws Exception {
        long id = lostJob(0, false);
        SyncJob original = onlyJob();
        UUID hold = Objects.requireNonNull(original.getHeldBy());
        var page = HeldTransaction.holdIn(
                fixtureSql.asCaller(transactions),
                jdbc,
                () -> assertThat(rows.shareHold(id, hold, workspace.getId())).isPresent());

        var next = server();
        page.commitAfter(CompletableFuture.runAsync(next.runs::tick, Thread::startVirtualThread), () -> {
            assertThat(onlyJob().getHeldBy()).isEqualTo(hold);
        });
        assertThat(next.reads).isEmpty();

        next.runs.tick();
        assertThat(next.reads).containsExactly(FULL);
        assertThatThrownBy(() -> SyncRunFence.run(original, connection.getLifecycleGeneration(), hold, this::storePage))
                .isInstanceOf(SyncRunLostException.class);
    }

    @Test
    void shouldLetTheHeartbeatTheProgressAndACancelPassAnOpenPage() throws Exception {
        long id = lostJob(0, false);
        UUID hold = Objects.requireNonNull(onlyJob().getHeldBy());
        var page = HeldTransaction.holdIn(
                fixtureSql.asCaller(transactions),
                jdbc,
                () -> assertThat(rows.shareHold(id, hold, workspace.getId())).isPresent());

        var others = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    assertThat(jobRows.touchHeartbeat(List.of(hold), workspace.getId()))
                            .isOne();
                    assertThat(jobRows.recordProgress(id, hold, 1, 2, Map.of(), workspace.getId()))
                            .isOne();
                    assertThat(jobRows.markCancelRequested(id, workspace.getId()))
                            .isOne();
                })),
                Thread::startVirtualThread);

        page.commitAfter(others, () -> assertThat(others).isCompleted());
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"0,false,PENDING", "1,false,PENDING", "2,false,FAILED", "0,true,CANCELLED", "2,true,CANCELLED"})
    void shouldEndAJobThatLosesItsServerAgainAndAgainOrThatAnAdminCancelled(
            int lost, boolean cancelRequested, SyncJobStatus expected) {
        lostJob(lost, cancelRequested);
        var next = server();
        next.busy = true;

        next.runs.tick();

        SyncJob job = onlyJob();
        assertThat(job.getStatus()).isEqualTo(expected);
        assertThat(job.getHeldBy()).isNull();
        assertThat(job.getLost()).isEqualTo(lost + 1);
        assertThat(job.getErrorSummary()).isEqualTo(expected == SyncJobStatus.FAILED ? SyncRuns.SERVER_LOST : null);
        assertThat(job.getFinishedAt() == null).isEqualTo(expected == SyncJobStatus.PENDING);
    }

    /** The previous release wrote no hold, and it only marked a waiting job that an admin canceled. */
    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"RUNNING,false,1,SUCCEEDED", "PENDING,true,0,CANCELLED"})
    void shouldTakeAJobOfThePreviousReleaseOnceWhenTwoServersLookAtTheSameTime(
            SyncJobStatus stored, boolean cancelRequested, int lost, SyncJobStatus expected) throws Exception {
        long id = lostJob(0, cancelRequested);
        fixtureRows.update("UPDATE sync_job SET held_by = NULL, status = ? WHERE id = ?", stored.name(), id);
        var admission = spy(requests);
        var claiming = new CyclicBarrier(2);
        doAnswer(call -> {
                    claiming.await(10, TimeUnit.SECONDS);
                    return call.callRealMethod();
                })
                .when(admission)
                .holdActiveSource(workspace.getId(), connection.getId());
        var servers = List.of(
                new Server(SyncRunsIntegrationTest::endWhenStopped, admission),
                new Server(SyncRunsIntegrationTest::endWhenStopped, admission));
        var recovering = servers.getFirst();
        recovering.busy = true;
        recovering.runs.tick();
        recovering.busy = false;
        var together = new CyclicBarrier(servers.size());

        try (var threads = Executors.newFixedThreadPool(servers.size())) {
            var ticks = servers.stream()
                    .map(server -> threads.submit(OrganizationJobs.captureCall(() -> {
                        together.await(10, TimeUnit.SECONDS);
                        server.runs.tick();
                        return null;
                    })))
                    .toList();
            for (var tick : ticks) tick.get(30, TimeUnit.SECONDS);
        }

        // A canceled job ends before it reads.
        assertThat(servers)
                .flatExtracting(server -> server.reads)
                .isEqualTo(expected == SyncJobStatus.CANCELLED ? List.of() : List.of(FULL));
        assertThat(onlyJob().getId()).isEqualTo(id);
        assertThat(onlyJob().getLost()).isEqualTo(lost);
        assertThat(onlyJob().getStatus()).isEqualTo(expected);
    }

    /** After a pause of the database, the row of a healthy job is old until the next heartbeat. */
    @UnboundEntryPoint
    @Test
    void shouldNotTakeItsOwnLiveJob() {
        var alone = new Server[1];
        alone[0] = new Server(handle -> {
            missHeartbeats();
            alone[0].runs.tick();
            storePage();
        });

        alone[0].runs.request(request(SyncJobTrigger.MANUAL), null);

        assertThat(alone[0].reads).containsExactly(FULL);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(onlyJob().getLost()).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldEndAWaitingJobAtOnceWhenAnAdminCancelsIt() {
        var busy = server();
        busy.busy = true;
        long id = Objects.requireNonNull(busy.runs
                .request(request(SyncJobTrigger.MANUAL), null)
                .orElseThrow()
                .getId());

        fixtureSql.asCaller(busy.jobs).requestCancel(workspace.getId(), id);

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(onlyJob().getFinishedAt()).isNotNull();
        var next = server();
        next.runs.tick();
        assertThat(next.reads).isEmpty();
    }

    /** The stop interrupts the thread, so a call to the provider can throw. */
    @UnboundEntryPoint
    @Test
    void shouldContinueAJobWhoseBodyThrowsWhileItsServerStops() {
        var stopped = new Server[1];
        stopped[0] = new Server(handle -> {
            stopped[0].jobs.stop();
            throw new IllegalStateException("interrupted");
        });

        stopped[0].runs.request(request(SyncJobTrigger.MANUAL), null);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);

        var next = server();
        next.runs.tick();
        assertThat(next.reads).containsExactly(FULL);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    /** The cancel reaches the row while its server stops, so the row must not wait for another one. */
    @Test
    void shouldEndAJobThatAnAdminCancelledBeforeItsServerStopped() {
        var stopped = new Server[1];
        stopped[0] = new Server(handle -> {
            stopped[0].jobs.stop();
            fixtureRows.update("UPDATE sync_job SET cancel_requested = true WHERE workspace_id = ?", workspace.getId());
            endWhenStopped(handle);
        });

        stopped[0].runs.request(request(SyncJobTrigger.MANUAL), null);

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(onlyJob().getFinishedAt()).isNotNull();
    }

    @Test
    void shouldReadASourceThatWasAddedDuringAJobRightAfterIt() {
        var server = new Server[1];
        server[0] = new Server(handle -> {
            if (server[0].reads.size() == 1) server[0].runs.sourceAdded(connection.toRef());
        });

        server[0].runs.request(request(SyncJobTrigger.MANUAL), null);

        assertThat(server[0].reads).containsExactly(FULL, WAITING);
        assertThat(jobs())
                .extracting(SyncJob::getStatus, SyncJob::getTrigger)
                .containsExactly(
                        tuple(SyncJobStatus.SUCCEEDED, SyncJobTrigger.MANUAL),
                        tuple(SyncJobStatus.SUCCEEDED, SyncJobTrigger.SYSTEM));
    }

    @Test
    void shouldReadASourceAtOnceWhenNoJobRuns() {
        var server = server();

        server.runs.sourceAdded(connection.toRef());

        assertThat(server.reads).containsExactly(WAITING);
    }

    @UnboundEntryPoint
    @Test
    void shouldWaitWhileTheWorkspaceIsPausedAndContinueAfterIt() {
        var server = new Server[1];
        server[0] = new Server(handle -> {
            if (server[0].reads.size() == 1) {
                fixtureSql.asCaller(workspaceLifecycle).suspendWorkspace(workspace.getWorkspaceSlug());
                handle.reportWarnings();
            }
        });
        server[0].runs.request(request(SyncJobTrigger.MANUAL), null);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);
        fixtureRows.update(
                "UPDATE sync_job SET heartbeat_at = now() - interval '1 hour' WHERE workspace_id = ?",
                workspace.getId());

        server[0].runs.tick();
        assertThat(server[0].reads).hasSize(1);
        // Nobody can start it, so it is no fault of the servers.
        assertThat(server[0].oldestWaitingSeconds(IntegrationKind.OUTLINE)).isZero();

        fixtureSql.asCaller(workspaceLifecycle).resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(server[0].oldestWaitingSeconds(IntegrationKind.OUTLINE)).isGreaterThanOrEqualTo(3600);
        server[0].runs.tick();
        assertThat(server[0].reads).hasSize(2);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    @UnboundEntryPoint
    @Test
    void shouldNeverContinueAJobOfAConnectionThatEnded() {
        var busy = server();
        busy.busy = true;
        busy.runs.request(request(SyncJobTrigger.MANUAL), null);

        ConnectionFixtures.end(fixtureSql.asCaller(connectionLifecycle), connection);

        var next = server();
        next.runs.tick();
        assertThat(next.reads).isEmpty();
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
    }

    @UnboundEntryPoint
    @Test
    void shouldTakeTheNextJobWhenOneCannotBeTaken() {
        var other = createWorkspace(
                "sync-runs-other", "Other", "sync-runs-other-org", AccountType.ORG, persistUser("other-owner"));
        var otherConnection = connectOutline(other, "team-2");
        fixtureSql.asCaller(requests).request(request(SyncJobTrigger.MANUAL), null);
        fixtureSql
                .asCaller(requests)
                .request(
                        new SyncJobRequest(
                                other.getId(),
                                otherConnection.getId(),
                                IntegrationKind.OUTLINE,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null);
        var admission = spy(requests);
        doThrow(new IllegalStateException("unexpected"))
                .when(admission)
                .holdActiveSource(workspace.getId(), connection.getId());

        var server = new Server(handle -> {}, admission);
        server.runs.tick();

        assertThat(server.reads).containsExactly(FULL);
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);
    }

    @UnboundEntryPoint
    @Test
    void shouldReleaseALostJobEvenWhenThisServerHasNoRunnerForItsTool() {
        long id = lostJob(0, false);
        fixtureRows.update("UPDATE sync_job SET kind = 'GITHUB', held_by = NULL WHERE id = ?", id);
        var guard = new SyncJobWorkspacePurgeGuard(fixtureSql.asCaller(jobRows));
        assertThat(guard.reasonToWait(workspace.getId()))
                .contains(
                        "This workspace has an active integration sync. Cancel the sync, wait for it to stop, then try again.");

        server().runs.tick();

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(guard.reasonToWait(workspace.getId())).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldPurgeAWorkspaceWhoseJobWaits() {
        var busy = server();
        busy.busy = true;
        busy.runs.request(request(SyncJobTrigger.MANUAL), null);

        var guard = new SyncJobWorkspacePurgeGuard(fixtureSql.asCaller(jobRows));
        assertThat(guard.reasonToWait(workspace.getId())).isEmpty();
        assertThat(fixtureSql.asCaller(workspaceLifecycle).purgeAgain(workspace.getId()))
                .isTrue();

        var next = server();
        next.runs.tick();
        assertThat(next.reads).isEmpty();
        assertThat(jobs()).isEmpty();
    }

    @Test
    void shouldKeepAWaitingJobWhenTheHistoryIsPruned() {
        var busy = server();
        busy.runs.request(request(SyncJobTrigger.MANUAL), null);
        busy.busy = true;
        busy.runs.request(request(SyncJobTrigger.MANUAL), null);
        fixtureRows.update(
                "UPDATE sync_job SET created_at = now() - interval '1 day' WHERE status = 'PENDING' AND workspace_id = ?",
                workspace.getId());

        transactions.executeWithoutResult(
                status -> assertThat(jobRows.pruneOldJobs(workspace.getId(), connection.getId(), 1))
                        .isZero());

        assertThat(jobs())
                .extracting(SyncJob::getStatus)
                .containsExactly(SyncJobStatus.SUCCEEDED, SyncJobStatus.PENDING);
    }

    /** The schedule counts from the last full read, so many reads of waiting sources must not push it out. */
    @Test
    void shouldKeepTheLastFullReadWhenTheHistoryIsPruned() {
        var server = server();
        server.runs.request(request(SyncJobTrigger.MANUAL), null);
        server.runs.request(request(SyncJobTrigger.SYSTEM), null);
        server.runs.request(request(SyncJobTrigger.SYSTEM), null);

        transactions.executeWithoutResult(
                status -> assertThat(jobRows.pruneOldJobs(workspace.getId(), connection.getId(), 1))
                        .isOne());

        assertThat(jobs())
                .extracting(SyncJob::getTrigger)
                .containsExactly(SyncJobTrigger.MANUAL, SyncJobTrigger.SYSTEM);
    }

    /** The schedule fires at three each night. */
    @UnboundEntryPoint
    @Test
    void shouldAskForTheScheduledReadOnceItsTimePassed() {
        var server = server();
        server.runs.request(request(SyncJobTrigger.MANUAL), null);
        server.runs.tick();
        assertThat(server.reads).containsExactly(FULL);

        finishedAgo("25 hours");
        server.runs.tick();
        server.runs.tick();

        assertThat(server.reads).containsExactly(FULL, FULL);
        assertThat(jobs().getLast().getTrigger()).isEqualTo(SyncJobTrigger.SCHEDULED);
    }

    /** A read of the waiting sources is no read of the connection, so it does not move the schedule. */
    @Test
    void shouldAskForTheScheduledReadAfterAReadOfTheWaitingSources() {
        var server = server();
        server.runs.request(request(SyncJobTrigger.MANUAL), null);
        finishedAgo("25 hours");
        server.runs.sourceAdded(connection.toRef());

        assertThat(server.reads).containsExactly(FULL, WAITING, FULL);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({
        "SUCCEEDED,1 minute,false",
        "SUCCEEDED,6 minutes,true",
        "SUCCEEDED_WITH_WARNINGS,6 minutes,true",
        "CANCELLED,1 minute,false",
        "CANCELLED,6 minutes,true",
        "FAILED,6 minutes,false"
    })
    void shouldReadTheSourcesThatStillWaitAfterARestExceptAfterAFailure(
            SyncJobStatus last, String interval, boolean expected) {
        var server = server();
        server.runs.request(request(SyncJobTrigger.MANUAL), null);
        fixtureRows.update(
                "UPDATE sync_job SET status = ?, finished_at = now() - ?::interval WHERE workspace_id = ?",
                last.name(),
                interval,
                workspace.getId());
        server.sourcesWait = true;

        server.runs.tick();

        assertThat(server.reads).hasSize(expected ? 2 : 1);
    }

    @UnboundEntryPoint
    @Test
    void shouldReportHowLongAJobWaitsThatAServerCanTake() {
        var server = new Server(handle -> {}, handle -> {});
        server.busy = true;
        server.runs.request(request(SyncJobTrigger.MANUAL), null);
        fixtureRows.update(
                "UPDATE sync_job SET created_at = now() - interval '10 minutes' WHERE workspace_id = ?",
                workspace.getId());

        server.runs.tick();
        assertThat(server.oldestWaitingSeconds(IntegrationKind.OUTLINE)).isBetween(600.0, 660.0);

        assertThat(server.oldestWaitingSeconds(IntegrationKind.GITHUB)).isZero();
        server.busy = false;
        server.runs.tick();
        server.runs.tick();
        assertThat(server.oldestWaitingSeconds(IntegrationKind.OUTLINE)).isZero();
    }
}
