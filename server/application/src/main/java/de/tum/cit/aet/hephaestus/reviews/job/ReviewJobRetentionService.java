package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.BoundedBatchPass;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Retention removes bulky terminal payloads before unreferenced rows; {@link ReviewRetentionProperties#payloadRetention} bounds payload lifetime. */
@ConditionalOnServerRole
@Component
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@WorkspaceAgnostic("Cross-workspace retention sweep; caller is @WorkspaceAgnostic maintenance job")
public class ReviewJobRetentionService {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobRetentionService.class);

    private final ReviewJobRepository jobRepository;
    private final AgentRuns runs;
    private final ReviewCompositionBasisRepository basisRepository;
    private final HandoffExpiry handoffs;
    private final PracticeStagingStore staging;
    private final EvidenceFolderPersonDataCatalog evidenceCopies;
    private final ReviewRetentionProperties retention;
    private final Clock clock;
    private final BoundedBatchPass pass;
    private final TransactionTemplate transactionTemplate;
    private final Counter stripped;
    private final Counter deleted;

    public ReviewJobRetentionService(
            ReviewJobRepository jobRepository,
            ReviewCompositionBasisRepository basisRepository,
            HandoffExpiry handoffs,
            PracticeStagingStore staging,
            EvidenceFolderPersonDataCatalog evidenceCopies,
            ReviewRetentionProperties retention,
            Clock clock,
            TransactionTemplate transactionTemplate,
            MeterRegistry meterRegistry,
            AgentRuns runs) {
        this.jobRepository = jobRepository;
        this.runs = runs;
        this.basisRepository = basisRepository;
        this.handoffs = handoffs;
        this.staging = staging;
        this.evidenceCopies = evidenceCopies;
        this.retention = retention;
        this.clock = clock;
        this.pass = new BoundedBatchPass(clock);
        this.transactionTemplate = transactionTemplate;
        this.stripped = Counter.builder(AgentMetrics.AGENT_JOB_RETENTION_STRIPPED)
                .description("Terminal review_job rows whose heavy payload columns were stripped to NULL")
                .register(meterRegistry);
        this.deleted = Counter.builder(AgentMetrics.AGENT_JOB_RETENTION_DELETED)
                .description("Terminal review_job rows deleted by the retention sweep")
                .register(meterRegistry);
    }

    /**
     * {@code @SchedulerLock} single-flights this across replicas: concurrent passes cannot go faster (the
     * batches serialize on row-level contention anyway) and only multiply lock/WAL pressure.
     * {@code lockAtMostFor} must stay above the seven passes' combined {@link BoundedBatchPass#DEFAULT_BUDGET}.
     */
    @Scheduled(fixedDelay = 6, initialDelay = 1, timeUnit = TimeUnit.HOURS)
    @SchedulerLock(name = "agent-job-retention", lockAtMostFor = "PT40M", lockAtLeastFor = "PT10S")
    public void runRetention() {
        pass.run(log, "staged-practices", () -> staging.discardUnusable(clock.instant(), pass.batchSize()));
        deleteUnusableCompositionInputs();
        deleteExpiredHandoffs();
        stripPayloads();
        expireSteps();
        deleteOldRows();
        retireReceiptsOfDeletedJobs();
    }

    private void deleteUnusableCompositionInputs() {
        Instant now = clock.instant();
        BoundedBatchPass.Result result = pass.run(log, "composition-inputs", () -> {
            Integer removed =
                    transactionTemplate.execute(status -> basisRepository.deleteUnusable(now, pass.batchSize()));
            return removed != null ? removed : 0;
        });
        if (result.affected() > 0) {
            log.info("Retention: deleted original composition inputs of {} review(s)", result.affected());
        }
    }

    /** A work-place handoff copies the work's evidence, so it goes when its copy deadline or its inputs expire. */
    private void deleteExpiredHandoffs() {
        Instant now = clock.instant();
        pass.run(log, "work-place-handoffs", () -> {
            Integer removed = transactionTemplate.execute(status -> handoffs.deleteExpired(now, pass.batchSize()));
            return removed != null ? removed : 0;
        });
    }

    private void stripPayloads() {
        Instant cutoff = clock.instant().minus(retention.payloadRetention());
        BoundedBatchPass.Result result = pass.run(log, "strip", () -> {
            Integer updated = transactionTemplate.execute(
                    status -> jobRepository.stripTerminalPayloads(cutoff, pass.batchSize()));
            int batchUpdated = updated != null ? updated : 0;
            if (batchUpdated > 0) {
                stripped.increment(batchUpdated);
            }
            return batchUpdated;
        });
        if (result.affected() > 0) {
            log.info(
                    "Retention: stripped payloads from {} terminal review_job row(s) completed before {}",
                    result.affected(),
                    cutoff);
        }
    }

    /** The contents of a step can quote the work as the payload does, so they live as long. */
    private void expireSteps() {
        Instant cutoff = clock.instant().minus(retention.payloadRetention());
        BoundedBatchPass.Result result = pass.run(log, "review-steps", () -> {
            Long cleared = transactionTemplate.execute(status -> jobRepository.expireSteps(cutoff, pass.batchSize()));
            return cleared != null ? Math.toIntExact(cleared) : 0;
        });
        if (result.affected() > 0) {
            log.info("Retention: deleted the contents of {} step(s) of ended review jobs", result.affected());
        }
    }

    private void retireReceiptsOfDeletedJobs() {
        BoundedBatchPass.Result result = pass.run(log, "evidence-receipts", () -> {
            Integer changed =
                    transactionTemplate.execute(status -> evidenceCopies.retireReceiptsOfDeletedJobs(pass.batchSize()));
            return changed != null ? changed : 0;
        });
        if (result.affected() > 0) {
            log.info("Retention: retired {} evidence-copy receipt(s) of deleted review jobs", result.affected());
        }
    }

    private void deleteOldRows() {
        Instant cutoff = clock.instant().minus(retention.rowRetention());
        BoundedBatchPass.Result result = pass.run(log, "delete", () -> {
            // A job's runs end with it, so its deleted rows take their ended runs, including a handed-off one, along.
            Integer removed = transactionTemplate.execute(status -> {
                var deletedJobs = jobRepository.deleteUnreferencedTerminalRowsOlderThan(cutoff, pass.batchSize());
                runs.retireAll(
                        deletedJobs.stream().flatMap(job -> job.runs().stream()).toList());
                return deletedJobs.size();
            });
            int batchDeleted = removed != null ? removed : 0;
            if (batchDeleted > 0) {
                deleted.increment(batchDeleted);
            }
            return batchDeleted;
        });
        if (result.affected() > 0) {
            log.info("Retention: deleted {} terminal review_job row(s) completed before {}", result.affected(), cutoff);
        }
    }
}
