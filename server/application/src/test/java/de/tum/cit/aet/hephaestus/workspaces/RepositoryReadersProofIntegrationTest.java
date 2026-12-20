package de.tum.cit.aet.hephaestus.workspaces;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProofState;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.VisibilityClass;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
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

    private static final long REPOSITORY = 456L;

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
    private IntegrationAttentionService attention;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private RepositoryReadersMeter meter;

    @Autowired
    private MeterRegistry meterRegistry;

    /** A monitor of {@link #REPOSITORY} in a new workspace whose GitHub connection reads it. */
    private RepositoryToMonitor monitor(String slug) {
        long installation = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE / 2);
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces, connections, WorkspaceTestFixtures.installationWorkspace(installation, slug), installation);
        jdbc.update("""
                INSERT INTO repository(provider_id, native_id, name, name_with_owner, html_url,
                    visibility, is_archived, is_disabled, is_private)
                VALUES (?, ?, 'project', 'course/project', 'https://github.com/course/project',
                    'UNKNOWN', false, false, false) ON CONFLICT DO NOTHING
                """, gitHub(), REPOSITORY);
        return monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "course/" + slug, REPOSITORY));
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
        return provider.beginReadersProof(scope(monitor), monitor.getId(), REPOSITORY, gitHub());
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
                        REPOSITORY,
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
        jdbc.update("UPDATE repository_to_monitor SET native_id = ? WHERE id = ?", REPOSITORY + 1, monitor.getId());

        confirm(observations, readOfTheOldRepository, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    @Test
    void shouldNotLetAnotherWorkspaceMarkThisMonitorUnavailable() {
        var monitor = monitor("unavailable-scope");
        var stranger = monitor("unavailable-stranger");
        confirm(observations, read(monitor), true);

        provider.recordRepositoryLoss(
                provider.beginReadersProof(scope(stranger), monitor.getId(), REPOSITORY, gitHub()));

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
        var otherReplica = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject(
                    "SELECT id FROM repository_to_monitor WHERE id = ? FOR UPDATE", Long.class, monitor.getId());
            jdbc.update(
                    "UPDATE repository_to_monitor SET proof_generation = proof_generation + 1 WHERE id = ?",
                    monitor.getId());
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> widening;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            widening = CompletableFuture.runAsync(() -> confirm(observations, publicRead, true));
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
            CompletableFuture.runAsync(() -> confirm(observations, read(monitor), false))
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
    void shouldShowOperatorsHowManyRepositoriesWaitForTheirReaders() {
        monitor("meter-waiting");

        meter.measure();

        long waiting = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM repository_to_monitor WHERE visibility_class = 'UNPROVEN'"
                        + " AND proof_reason = 'AWAITING_READERS'",
                Long.class));
        assertThat(waiting).isPositive();
        assertThat(meterRegistry
                        .get(WorkspaceMetrics.MONITORED_REPOSITORY_READERS)
                        .tags(
                                "visibility_class",
                                "UNPROVEN",
                                "proof_state",
                                "PENDING",
                                "proof_reason",
                                "AWAITING_READERS")
                        .gauge()
                        .value())
                .isEqualTo((double) waiting);
    }

    @Test
    void shouldCountARevokedGitLabConnectionAsFailedUntilSyncCanCheckTheProjectAgain() {
        var source = ensureGitLabProvider();
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("paused-readers"),
                source.getServerUrl());
        var monitor =
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "lab/project", REPOSITORY));
        long scope = scope(monitor);
        long connection = connections
                .findActive(scope, IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        connectionService.rotateBearerToken(scope, IntegrationKind.GITLAB, new BearerToken("refused", null), null);
        var before =
                provider.beginReadersProof(scope, monitor.getId(), REPOSITORY, Objects.requireNonNull(source.getId()));
        attention.report(connection, scope, Problem.CREDENTIAL_EXPIRING, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        attention.observeCredential(IntegrationKind.GITLAB, scope, "refused", true);
        provider.recordRepositoryReaders(before, new ReaderListing.NotListable());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        var paused = meterRegistry.counter(
                WorkspaceMetrics.WORKSPACE_SYNC_PAUSED, "kind", "gitlab", "reason", "credential_revoked");
        double initial = paused.count();
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isEmpty();
        assertThat(paused.count()).isGreaterThan(initial);
        assertThat(connections
                        .findActive(scope, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .getAttentionProblem())
                .isEqualTo(Problem.CREDENTIAL_REVOKED);

        assertFailedOutsideWaitingGauge(monitor, ProofReason.CREDENTIAL_REVOKED);

        connectionService.rotateBearerToken(scope, IntegrationKind.GITLAB, new BearerToken("replacement", null), null);
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isPresent();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        var fresh = provider.beginReadersProof(scope, monitor.getId(), REPOSITORY, before.providerId());
        provider.recordRepositoryReaders(fresh, new ReaderListing.NotListable());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED READERS_NOT_LISTABLE");
    }

    @Test
    void shouldKeepAnUnavailableRepositoryOutOfTheWaitUntilAFreshAnswerAfterRepair() {
        var monitor = monitor("unavailable-repair");
        long workspace = scope(monitor);
        long id = monitor.getId();
        var before = read(monitor);
        long connection = Objects.requireNonNull(before.credential()).connectionId();
        provider.recordRepositoryLoss(before);
        provider.recordRepositoryLoss(read(monitor));
        var reserved = monitors.findById(id).orElseThrow();
        assertThat(reserved.getUnavailableRetryAt()).isAfter(databaseTime());

        attention.report(connection, workspace, Problem.CREDENTIAL_REVOKED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        attention.report(connection, workspace, Problem.CREDENTIAL_REVOKED, true);

        var repaired = monitors.findById(id).orElseThrow();
        assertThat(repaired.getUnavailableSince()).isEqualTo(reserved.getUnavailableSince());
        assertThat(repaired.getUnavailableRetryAt()).isEqualTo(reserved.getUnavailableRetryAt());
        assertThat(provider.deferUnavailableRepository(workspace, id)).isTrue();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertFailedOutsideWaitingGauge(monitor, ProofReason.RESOURCE_UNAVAILABLE);

        provider.retryUnavailableRepository(workspace, id);
        assertThat(provider.deferUnavailableRepository(workspace, id)).isFalse();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        confirm(observations, read(monitor), true);
        assertThat(provider.isRepositoryUnavailable(workspace, id)).isFalse();
        assertThat(monitors.findById(id).orElseThrow().getUnavailableRetryAt()).isNull();
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }

    private void assertFailedOutsideWaitingGauge(RepositoryToMonitor monitor, ProofReason reason) {
        // Give both monitors distinct ages after the proof-change trigger has stamped the failure.
        var waitingMonitor = monitor("waiting-control");
        jdbc.update(
                "UPDATE repository_to_monitor SET proof_changed_at = now() - interval '2 days' WHERE id = ?",
                waitingMonitor.getId());
        jdbc.update(
                "UPDATE repository_to_monitor SET proof_changed_at = now() - interval '3 days' WHERE id = ?",
                monitor.getId());
        meter.measure();
        assertThat(meterRegistry
                        .get(WorkspaceMetrics.MONITORED_REPOSITORY_READERS)
                        .tags("proof_state", "FAILED", "proof_reason", reason.name())
                        .gauge()
                        .value())
                .isPositive();
        double waiting = meterRegistry
                .get(WorkspaceMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                .gauge()
                .value();
        assertThat(waiting)
                .isGreaterThanOrEqualTo((double) Duration.ofDays(2).toSeconds())
                .isLessThan((double) Duration.ofDays(3).toSeconds());
    }

    @Test
    void shouldRequireAFreshPublicAnswerAfterRepairAndIgnoreAWebhookWarning() {
        var monitor = monitor("public-repair");
        confirm(observations, read(monitor), true);
        var before = read(monitor);
        long connection = Objects.requireNonNull(before.credential()).connectionId();
        attention.report(connection, scope(monitor), Problem.WEBHOOK_UNAVAILABLE, false);
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        attention.report(connection, scope(monitor), Problem.CREDENTIAL_REVOKED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getRepositoryVisibilityConfirmedAt())
                .isNull();
        attention.report(connection, scope(monitor), Problem.CREDENTIAL_REVOKED, true);
        confirm(observations, before, true);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        confirm(observations, read(monitor), true);
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }

    /** A proof that waits shows its age; the alert reads the oldest one. */
    @Test
    void shouldShowOperatorsHowLongTheLongestWaitingProofHasWaited() {
        var monitor = monitor("meter-age");
        jdbc.update(
                "UPDATE repository_to_monitor SET proof_changed_at = now() - interval '2 days' WHERE id = ?",
                monitor.getId());

        meter.measure();

        assertThat(meterRegistry
                        .get(WorkspaceMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo((double) Duration.ofDays(2).toSeconds());
    }

    /**
     * A proof that no sync renewed waits as much as a pending one: it stays proven in the table, and readers treat it as
     * unproven once it is too old. The gauge counts it from its last renewal.
     */
    @Test
    void shouldShowAProvenProofThatNoSyncRenewedAsWaiting() {
        var monitor = monitor("meter-unrenewed");
        confirm(observations, read(monitor), true);
        jdbc.update(
                "UPDATE repository_to_monitor SET readers_synced_at = now() - interval '400 days' WHERE id = ?",
                monitor.getId());

        meter.measure();

        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        assertThat(meterRegistry
                        .get(WorkspaceMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo((double) Duration.ofDays(400).toSeconds());
    }

    /**
     * The gauge reads across workspaces, so it carries only counts: no repository name, no workspace and no person,
     * and each label takes one of a closed set of values.
     */
    @Test
    void shouldExposeOnlyCountsUnderClosedLabelsInTheOperatorGauge() {
        monitor("meter-labels");

        meter.measure();

        assertThat(Arrays.stream(RepositoryReadersCount.class.getRecordComponents())
                        .map(component ->
                                component.getName() + ":" + component.getType().getSimpleName()))
                .containsExactly(
                        "visibilityClass:VisibilityClass",
                        "proofState:ProofState",
                        "proofReason:ProofReason",
                        "monitors:long",
                        "oldestActiveWait:Instant");
        var gauges = meterRegistry
                .find(WorkspaceMetrics.MONITORED_REPOSITORY_READERS)
                .gauges();
        assertThat(gauges).isNotEmpty();
        Set<String> classes = names(VisibilityClass.values());
        Set<String> states = names(ProofState.values());
        Set<String> reasons = names(ProofReason.values());
        for (Gauge gauge : gauges) {
            var tags = gauge.getId().getTags().stream().collect(Collectors.toMap(Tag::getKey, Tag::getValue));
            assertThat(tags).containsOnlyKeys("visibility_class", "proof_state", "proof_reason");
            assertThat(classes).contains(tags.get("visibility_class"));
            assertThat(states).contains(tags.get("proof_state"));
            assertThat(reasons).contains(tags.get("proof_reason"));
        }
    }

    private static Set<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toSet());
    }
}
