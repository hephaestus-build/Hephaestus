package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures.connected;
import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.VisibilityClass;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofState;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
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
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectedProjectRepository projects;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SyncTargetProvider provider;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private RepositoryReadersMeter meter;

    @Autowired
    private MeterRegistry meterRegistry;

    /** A test of the meter runs without an organization, as its schedule does. Its rows belong to one. */
    @BeforeEach
    void callAsTheOrganization() {
        workspaces = fixtureSql.asCaller(workspaces);
        connections = fixtureSql.asCaller(connections);
        monitors = fixtureSql.asCaller(monitors);
        projects = fixtureSql.asCaller(projects);
        gitProviderRepository = fixtureSql.asCaller(gitProviderRepository);
        observations = fixtureSql.asCaller(observations);
        provider = fixtureSql.asCaller(provider);
        recorder = fixtureSql.asCaller(recorder);
        tokenReplacement = fixtureSql.asCaller(tokenReplacement);
    }

    /** A monitor of {@link #REPOSITORY} in a new workspace whose GitHub connection reads it. */
    private ConnectedRepository monitor(String slug) {
        long installation = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE / 2);
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces, connections, WorkspaceTestFixtures.installationWorkspace(installation, slug), installation);
        jdbc.update("""
                INSERT INTO github.repository(server_id, native_id, name, name_with_owner, html_url,
                    visibility, is_archived, is_disabled, is_private)
                VALUES (?, ?, 'project', 'course/project', 'https://github.com/course/project',
                    'UNKNOWN', false, false, false) ON CONFLICT DO NOTHING
                """, gitHub(), REPOSITORY);
        return monitors.saveAndFlush(connectedRepository(workspace, "course/" + slug, REPOSITORY));
    }

    private String proof(ConnectedRepository monitor) {
        return proof("github.repository_proof", monitor.getId());
    }

    private String proof(ConnectedProject project) {
        return proof("gitlab.project_proof", project.getId());
    }

    private String proof(String view, long id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason FROM " + view
                        + " WHERE monitor_id = ?",
                String.class,
                id));
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT statement_timestamp()", OffsetDateTime.class))
                .toInstant();
    }

    private long gitHub() {
        return Objects.requireNonNull(ensureGitHubProvider().getId());
    }

    private long scope(ConnectedRepository monitor) {
        return monitor.getWorkspaceId();
    }

    /** A read of the monitored repository that begins now, as the GitHub sync begins one before it asks GitHub. */
    private ReadersRead read(ConnectedRepository monitor) {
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
        jdbc.update(
                "UPDATE github.connected_repository SET native_id = ? WHERE id = ?", REPOSITORY + 1, monitor.getId());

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
        var otherReplica =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    jdbc.queryForObject(
                            "SELECT id FROM github.connected_repository WHERE id = ? FOR UPDATE",
                            Long.class,
                            monitor.getId());
                    jdbc.update(
                            "UPDATE github.connected_repository SET proof_generation = proof_generation + 1 WHERE id = ?",
                            monitor.getId());
                    holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    awaitLatch(release);
                })));
        CompletableFuture<Void> widening;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            widening =
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> confirm(observations, publicRead, true)));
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
            CompletableFuture.runAsync(OrganizationJobs.capture(() -> confirm(observations, read(monitor), false)))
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

    @UnboundEntryPoint
    @Test
    void shouldShowOperatorsHowManyRepositoriesWaitForTheirReaders() {
        monitor("meter-waiting");

        meter.measure();

        long waiting = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.repository_proof WHERE visibility_class = 'UNPROVEN'"
                        + " AND proof_reason = 'AWAITING_READERS'",
                Long.class));
        assertThat(waiting).isPositive();
        assertThat(meterRegistry
                        .get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS)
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

    @UnboundEntryPoint
    @Test
    void shouldCountARevokedGitLabConnectionAsFailedUntilSyncCanCheckTheProjectAgain() {
        // The replacement of the refused token starts a sync, and no host has this name.
        var source = gitProviderRepository.save(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://readers-proof.gitlab.example.test"));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("paused-readers"),
                source.getServerUrl());
        long scope = Objects.requireNonNull(workspace.getId());
        var monitor = projects.saveAndFlush(
                connected(scope, WorkspaceTestFixtures.sourceId(scope), "lab/project", REPOSITORY));
        long connection = connections
                .findActive(scope, IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        ConnectionFixtures.storeToken(tokenReplacement, connections, scope, IntegrationKind.GITLAB, "refused");
        var before =
                provider.beginReadersProof(scope, monitor.getId(), REPOSITORY, Objects.requireNonNull(source.getId()));
        recorder.report(connection, scope, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        recorder.observeCredential(IntegrationKind.GITLAB, scope, "refused", true);
        provider.recordRepositoryReaders(before, new ReaderListing.NotListable());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        var paused = meterRegistry.counter(
                MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED, "kind", "gitlab", "reason", "credential_revoked");
        double initial = paused.count();
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isEmpty();
        assertThat(paused.count()).isGreaterThan(initial);
        assertThat(ConnectionFixtures.problemsOf(
                        connections.findActive(scope, IntegrationKind.GITLAB).orElseThrow()))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED, ConnectionProblemType.CREDENTIAL_EXPIRING);

        assertFailedOutsideWaitingGauge("gitlab.connected_project", monitor.getId(), ProofReason.CREDENTIAL_REVOKED);

        ConnectionFixtures.storeToken(tokenReplacement, connections, scope, IntegrationKind.GITLAB, "replacement");
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isPresent();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        var fresh = provider.beginReadersProof(scope, monitor.getId(), REPOSITORY, before.serverId());
        provider.recordRepositoryReaders(fresh, new ReaderListing.NotListable());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED READERS_NOT_LISTABLE");

        provider.recordRepositoryReaders(
                provider.beginReadersProof(scope, monitor.getId(), REPOSITORY, before.serverId()),
                new ReaderListing.Listed(Set.of(11L)));
        assertThat(readers(monitor)).containsExactly(11L);
        ConnectionFixtures.storeToken(tokenReplacement, connections, scope, IntegrationKind.GITLAB, "next");
        assertThat(readers(monitor))
                .as("the readers go with the credential that listed them")
                .isEmpty();
    }

    private static List<Long> readers(ConnectedProject project) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT reader_native_id FROM gitlab.project_access WHERE connected_project_id = ? ORDER BY 1",
                        Long.class,
                        project.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    @UnboundEntryPoint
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

        recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, true);

        var repaired = monitors.findById(id).orElseThrow();
        assertThat(repaired.getUnavailableSince()).isEqualTo(reserved.getUnavailableSince());
        assertThat(repaired.getUnavailableRetryAt()).isEqualTo(reserved.getUnavailableRetryAt());
        assertThat(provider.deferUnavailableRepository(workspace, id)).isTrue();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertFailedOutsideWaitingGauge("github.connected_repository", id, ProofReason.RESOURCE_UNAVAILABLE);

        provider.retryUnavailableRepository(workspace, id);
        assertThat(provider.deferUnavailableRepository(workspace, id)).isFalse();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        confirm(observations, read(monitor), true);
        assertThat(provider.isRepositoryUnavailable(workspace, id)).isFalse();
        assertThat(monitors.findById(id).orElseThrow().getUnavailableRetryAt()).isNull();
        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
    }

    private void waitSince(ConnectedRepository monitor, int days) {
        waitSince("github.connected_repository", monitor.getId(), days);
    }

    private void waitSince(String table, long id, int days) {
        jdbc.update(
                "UPDATE " + table + " SET proof_changed_at = now() - make_interval(days => ?) WHERE id = ?", days, id);
    }

    private void assertFailedOutsideWaitingGauge(String table, long id, ProofReason reason) {
        // Give both monitors distinct ages after the proof-change trigger has stamped the failure.
        var waitingMonitor = monitor("waiting-control");
        waitSince(waitingMonitor, 2);
        waitSince(table, id, 3);
        meter.measure();
        assertThat(meterRegistry
                        .get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS)
                        .tags("proof_state", "FAILED", "proof_reason", reason.name())
                        .gauge()
                        .value())
                .isPositive();
        double waiting = meterRegistry
                .get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS_WAITING)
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

    /** A proof that waits shows its age; the alert reads the oldest one. */
    @UnboundEntryPoint
    @Test
    void shouldShowOperatorsHowLongTheLongestWaitingProofHasWaited() {
        var monitor = monitor("meter-age");
        waitSince(monitor, 2);

        meter.measure();

        assertThat(meterRegistry
                        .get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo((double) Duration.ofDays(2).toSeconds());
    }

    /**
     * A proof that no sync renewed waits as much as a pending one: it stays proven in the table, and readers treat it as
     * unproven once it is too old. The gauge counts it from its last renewal.
     */
    @UnboundEntryPoint
    @Test
    void shouldShowAProvenProofThatNoSyncRenewedAsWaiting() {
        var monitor = monitor("meter-unrenewed");
        confirm(observations, read(monitor), true);
        jdbc.update(
                "UPDATE github.connected_repository SET readers_synced_at = now() - interval '400 days' WHERE id = ?",
                monitor.getId());

        meter.measure();

        assertThat(proof(monitor)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        assertThat(meterRegistry
                        .get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo((double) Duration.ofDays(400).toSeconds());
    }

    /**
     * The gauge reads across workspaces, so it exposes only counts: no repository name, no workspace and no person,
     * and each label takes one of a closed set of values.
     */
    @UnboundEntryPoint
    @Test
    void shouldExposeOnlyCountsUnderClosedLabelsInTheOperatorGauge() {
        monitor("meter-labels");

        meter.measure();

        var gauges = meterRegistry
                .find(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS)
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
