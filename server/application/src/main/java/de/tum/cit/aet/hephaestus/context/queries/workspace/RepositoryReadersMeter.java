package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.context.access.spi.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.context.sync.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Counts monitored repositories by visibility class, proof state and proof reason, and measures how long the proof
 * that has waited longest has waited. A repository whose readers stay unproven waits in mentoring, and a listing that
 * keeps stopping (rate limit, partial answer) does not show in the sync status, so operators read it here. Every
 * replica measures, so the gauge does not depend on which replica syncs. A repository that the sync lists keep out
 * counts, and its wait does not: no sync is due for it, and its wait would hide a renewal that failed.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("Reads the proof of every workspace's monitored repositories for operator gauges, which expose one"
        + " count for each combination of class, proof state and reason and the longest wait, with no repository name")
public class RepositoryReadersMeter {

    private static final Logger log = LoggerFactory.getLogger(RepositoryReadersMeter.class);

    private final OrganizationJobs organizations;
    private final List<ToolRepositoryAccess> tools;
    private final RepositoryScopeFilter scopeFilter;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionStatus sources;
    private final TransactionTemplate transactions;
    private final MultiGauge readers;

    /** Seconds since the longest-waiting proof was last current; NaN when no proof exists. */
    private final AtomicReference<Double> waitingSeconds = new AtomicReference<>(Double.NaN);

    public RepositoryReadersMeter(
            OrganizationJobs organizations,
            List<ToolRepositoryAccess> tools,
            WorkspaceProviderAccounts accounts,
            ConnectionStatus sources,
            RepositoryScopeFilter scopeFilter,
            TransactionTemplate transactions,
            MeterRegistry meterRegistry) {
        this.organizations = organizations;
        this.tools = tools;
        this.accounts = accounts;
        this.sources = sources;
        this.scopeFilter = scopeFilter;
        this.transactions = transactions;
        this.readers = MultiGauge.builder(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS)
                .description("Monitored repositories by visibility class, proof state and proof reason")
                .register(meterRegistry);
        Gauge.builder(
                        MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS_WAITING,
                        waitingSeconds,
                        AtomicReference::get)
                .description(
                        "How long the longest-waiting proof of a monitored repository's readers has waited for its listing or renewal")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    /** The proofs of one organization, and since when those that wait for a sync wait. */
    private record Measured(List<MonitoredReadersProof> proofs, List<Instant> waiting) {}

    @InstallationJob("Only the counts over all organizations leave this pass. Each organization is read on its own.")
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void measure() {
        List<Measured> measured;
        try {
            measured = organizations.active().stream()
                    .map(organization -> organization.bind().call(this::read))
                    .toList();
        } catch (RuntimeException e) {
            // Keep the last values: a database blip must not read as "every repository is proven".
            log.warn(
                    "Repository readers count failed, keeping last values: errorType={}",
                    e.getClass().getName());
            return;
        }
        readers.register(
                measured.stream()
                        .flatMap(organization -> organization.proofs().stream())
                        .collect(Collectors.groupingBy(
                                proof -> Tags.of(
                                        "visibility_class", proof.visibilityClass(),
                                        "proof_state", proof.proofState(),
                                        "proof_reason", proof.proofReason()),
                                Collectors.counting()))
                        .entrySet()
                        .stream()
                        .map(count -> MultiGauge.Row.of(count.getKey(), count.getValue()))
                        .toList(),
                true);
        Instant now = Instant.now();
        waitingSeconds.set(measured.stream()
                .flatMap(organization -> organization.waiting().stream())
                .min(Comparator.naturalOrder())
                .map(waitingSince ->
                        (double) Duration.between(waitingSince, now).toSeconds())
                .orElse(Double.NaN));
    }

    private Measured read() {
        var proofs = Objects.requireNonNull(transactions.execute(status -> organizations.workspaces())).stream()
                .flatMap(workspace -> OrganizationJobs.workspace(workspace)
                        .call(() -> tools.stream()
                                .flatMap(tool -> tool.proofs(workspace).stream())
                                .toList())
                        .stream())
                .toList();
        var active =
                accounts.activeSourceAccounts().stream().map(SourceAccount::id).collect(Collectors.toSet());
        var paths = sources.activeSourcePaths();
        return new Measured(
                proofs,
                proofs.stream()
                        .filter(MonitoredReadersProof::isWaiting)
                        .filter(proof -> active.contains(proof.workspaceId())
                                && paths.get(proof.connectionId()) != null
                                && scopeFilter.isRepositoryAllowed(proof.nameWithOwner()))
                        .map(MonitoredReadersProof::waitingSince)
                        .filter(Objects::nonNull)
                        .toList());
    }
}
