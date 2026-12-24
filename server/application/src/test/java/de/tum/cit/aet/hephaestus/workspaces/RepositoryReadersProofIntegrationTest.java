package de.tum.cit.aet.hephaestus.workspaces;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReadersRead;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The GitHub sync proves who can see a monitored repository. An answer that narrows always applies; an answer that
 * widens applies only if no answer applied since its read began. The tests interleave the reads step by step.
 */
class RepositoryReadersProofIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private final long repository = Unique.id();

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositorySyncTargets provider;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionProblemRecorder recorder;

    /** A monitor of {@link #repository} in a new workspace whose GitHub connection reads it. */
    private RepositoryToMonitor monitor(String slug) {
        long installation = Unique.id();
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces, connections, WorkspaceTestFixtures.installationWorkspace(installation, slug), installation);
        jdbc.update("""
                INSERT INTO repository(provider_id, native_id, name, name_with_owner, html_url,
                    visibility, is_archived, is_disabled, is_private)
                VALUES (?, ?, 'project', ?, 'https://github.com/course/project',
                    'UNKNOWN', false, false, false) ON CONFLICT DO NOTHING
                """, gitHub(), repository, "course-" + repository + "/project");
        return monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "course/" + slug, repository));
    }

    private String proof(RepositoryToMonitor monitor) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason FROM repository_to_monitor"
                        + " WHERE id = ?",
                String.class,
                monitor.getId()));
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT statement_timestamp()", OffsetDateTime.class))
                .toInstant();
    }

    private long gitHub() {
        return Objects.requireNonNull(ensureGitHubProvider().getId());
    }

    private long scope(RepositoryToMonitor monitor) {
        return Objects.requireNonNull(monitor.getWorkspace()).getId();
    }

    /** A read of the monitored repository that begins now, as the GitHub sync begins one before it asks GitHub. */
    private ReadersRead read(RepositoryToMonitor monitor) {
        return provider.beginReadersProof(scope(monitor), monitor.getId(), repository, gitHub());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAccessLossWhenMetadataSuccessAndLossOverlap(boolean lossArrivesFirst) {
        var monitor = monitor("access-loss-" + lossArrivesFirst);
        ReadersRead success = read(monitor);
        if (lossArrivesFirst) {
            provider.recordRepositoryLoss(read(monitor));
        }

        confirm(observations, success, true);

        if (!lossArrivesFirst) {
            provider.recordRepositoryLoss(read(monitor));
        }

        var stored = monitors.findById(monitor.getId()).orElseThrow();
        assertThat(stored.getUnavailableSince()).isNotNull();
        assertThat(stored.getUnavailableRetryAt()).isNotNull();
        assertThat(stored.getRepositoryVisibilityConfirmedAt()).isNull();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
    }

    @Test
    void shouldOpenARepositoryThatGitHubShowedPublicAndCloseItWhenGitHubShowsItNotPublic() {
        var monitor = monitor("public-then-private");

        var before = databaseTime();
        var read = read(monitor);
        assertThat(read.requestedAt()).isBetween(before, databaseTime());
        confirm(observations, read, true);
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getReaders().getReadersSyncedAt())
                .as("the proof counts from the request of the read that gave it")
                .isEqualTo(read.requestedAt());

        confirm(observations, read(monitor), false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** Two syncs overlap: the one that read "public" answers after the one that read "not public". */
    @Test
    void shouldKeepANarrowingAnswerWhenAnOverlappingPublicAnswerArrivesLater() {
        var monitor = monitor("overlap");
        ReadersRead publicRead = read(monitor);
        ReadersRead privateRead = read(monitor);

        confirm(observations, privateRead, false);
        confirm(observations, publicRead, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** The replica whose clock runs ahead stamps a later request time, and still does not undo the loss of access. */
    @Test
    void shouldKeepALossOfAccessWhateverTheReplicaClocksSay() {
        var monitor = monitor("clock-skew");
        var other = monitor("clock-skew-elsewhere");
        confirm(observations, read(other), true);
        ReadersRead started = read(monitor);

        provider.recordRepositoryLoss(read(monitor));
        confirm(
                observations,
                new ReadersRead(
                        started.scopeId(),
                        started.syncTargetId(),
                        repository,
                        gitHub(),
                        started.generation(),
                        Instant.now().plusSeconds(86_400),
                        started.credential()),
                true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertThat(proof(other))
                .as("another workspace keeps its proof")
                .isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }

    /** A queued sync read the repository that the monitor named before its identity was repaired. */
    @Test
    void shouldNotProveAMonitorThatNamesAnotherRepositoryThanTheRead() {
        var monitor = monitor("identity-moved");
        ReadersRead readOfTheOldRepository = read(monitor);
        jdbc.update("UPDATE repository_to_monitor SET native_id = ? WHERE id = ?", repository + 1, monitor.getId());

        confirm(observations, readOfTheOldRepository, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    @Test
    void shouldNotLetAnotherWorkspaceMarkThisMonitorUnavailable() {
        var monitor = monitor("unavailable-scope");
        var stranger = monitor("unavailable-stranger");
        confirm(observations, read(monitor), true);

        provider.recordRepositoryLoss(
                provider.beginReadersProof(scope(stranger), monitor.getId(), repository, gitHub()));

        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }

    /**
     * Another replica holds the monitor's row lock while it applies a narrowing answer. A public answer from a read
     * that began earlier waits for that lock, then sees the committed generation and does not apply.
     */
    @Test
    void shouldWaitForAnotherReplicasAnswerOnTheSameMonitor() throws Exception {
        var monitor = monitor("contended");
        ReadersRead publicRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var otherReplica = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> {
                    jdbc.queryForObject(
                            "SELECT id FROM repository_to_monitor WHERE id = ? FOR UPDATE",
                            Long.class,
                            monitor.getId());
                    jdbc.update(
                            "UPDATE repository_to_monitor SET proof_generation = proof_generation + 1 WHERE id = ?",
                            monitor.getId());
                    holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    awaitLatch(release);
                }),
                Thread::startVirtualThread);
        CompletableFuture<Void> widening;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            widening = CompletableFuture.runAsync(
                    () -> confirm(observations, publicRead, true), Thread::startVirtualThread);
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                    Long.class,
                                    holder))
                            .as("the public answer waits for the other replica's row lock")
                            .isEqualTo(1L));
        } finally {
            release.countDown();
        }
        otherReplica.get(30, TimeUnit.SECONDS);
        widening.get(30, TimeUnit.SECONDS);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /**
     * Another replica commits a narrowing answer while this transaction already holds the monitor entity; this
     * transaction then applies an older public read. The provider reads the committed row again under its lock.
     */
    @Test
    void shouldReadTheCommittedProofAlsoWhenTheCallerAlreadyHoldsTheMonitor() {
        var monitor = monitor("held-monitor");
        ReadersRead publicRead = read(monitor);

        transactions.executeWithoutResult(status -> {
            var held = monitors.findById(monitor.getId()).orElseThrow();
            assertThat(held.getReaders().getProofGeneration()).isEqualTo(publicRead.generation());
            CompletableFuture.runAsync(() -> confirm(observations, read(monitor), false), Thread::startVirtualThread)
                    .join();

            confirm(observations, publicRead, true);
        });

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldRequireAFreshPublicAnswerAfterRepairAndIgnoreAWebhookWarning() {
        var monitor = monitor("public-repair");
        confirm(observations, read(monitor), true);
        var before = read(monitor);
        long connection = Objects.requireNonNull(before.credential()).connectionId();
        recorder.report(connection, scope(monitor), ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        recorder.report(connection, scope(monitor), ConnectionProblemType.CREDENTIAL_REFUSED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getRepositoryVisibilityConfirmedAt())
                .isNull();
        recorder.report(connection, scope(monitor), ConnectionProblemType.CREDENTIAL_REFUSED, true);
        confirm(observations, before, true);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        confirm(observations, read(monitor), true);
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }
}
