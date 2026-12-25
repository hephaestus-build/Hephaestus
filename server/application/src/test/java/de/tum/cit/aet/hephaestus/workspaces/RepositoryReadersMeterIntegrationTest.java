package de.tum.cit.aet.hephaestus.workspaces;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofState;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.workspaces.spi.VisibilityClass;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the gauges tell operators about the proofs of {@link RepositoryReadersProofIntegrationTest}. They count every
 * monitored repository of the instance and show the oldest wait of all.
 */
class RepositoryReadersMeterIntegrationTest extends AbstractWorkspaceIntegrationTest {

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
    private ConnectionProblemRecorder recorder;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private RepositoryReadersMeter meter;

    @Autowired
    private MeterRegistry meterRegistry;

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
        // The replacement of the refused token starts a sync, and no host has this name.
        var source = gitProviderRepository.save(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://readers-proof.gitlab.example.test"));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(Unique.name("paused-readers")),
                source.getServerUrl());
        var monitor =
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "lab/project", repository));
        long scope = scope(monitor);
        long connection = connections
                .findActive(scope, IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        ConnectionFixtures.storeToken(tokenReplacement, connections, scope, IntegrationKind.GITLAB, "refused");
        var before =
                provider.beginReadersProof(scope, monitor.getId(), repository, Objects.requireNonNull(source.getId()));
        recorder.report(connection, scope, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        recorder.observeCredential(IntegrationKind.GITLAB, scope, "refused", true);
        provider.recordRepositoryReaders(before, new ReaderListing.NotListable());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        var paused = meterRegistry.counter(
                WorkspaceMetrics.WORKSPACE_SYNC_PAUSED, "kind", "gitlab", "reason", "credential_revoked");
        double initial = paused.count();
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isEmpty();
        assertThat(paused.count()).isGreaterThan(initial);
        assertThat(ConnectionFixtures.problemsOf(
                        connections.findActive(scope, IntegrationKind.GITLAB).orElseThrow()))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED, ConnectionProblemType.CREDENTIAL_EXPIRING);

        assertFailedOutsideWaitingGauge(monitor, ProofReason.CREDENTIAL_REVOKED);

        ConnectionFixtures.storeToken(tokenReplacement, connections, scope, IntegrationKind.GITLAB, "replacement");
        assertThat(provider.getSyncSession(scope, IntegrationKind.GITLAB)).isPresent();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        var fresh = provider.beginReadersProof(scope, monitor.getId(), repository, before.providerId());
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

        recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, true);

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
     * The gauge reads across workspaces, so it exposes only counts: no repository name, no workspace and no person,
     * and each label takes one of a closed set of values.
     */
    @Test
    void shouldExposeOnlyCountsUnderClosedLabelsInTheOperatorGauge() {
        monitor("meter-labels");

        meter.measure();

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
