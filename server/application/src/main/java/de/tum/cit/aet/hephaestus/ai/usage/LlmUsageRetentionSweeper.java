package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies storage limitation to the append-only spend ledger: usage older than
 * {@link LlmUsageProperties#retention} is deleted, in {@link BoundedBatchPass} batches so the
 * recorder appending to the same table is never held up by one unbounded statement.
 */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("Retention removes expired usage rows across all workspaces")
public class LlmUsageRetentionSweeper {

    private static final Logger log = LoggerFactory.getLogger(LlmUsageRetentionSweeper.class);

    private final LlmUsageEventRepository repository;
    private final LedgerPlaces places;
    private final LlmUsageProperties properties;
    private final Clock clock;
    private final BoundedBatchPass pass;
    private final TransactionTemplate transactionTemplate;
    private final CleanupRuns.Cleanup cleanup;

    public LlmUsageRetentionSweeper(
            LlmUsageEventRepository repository,
            LedgerPlaces places,
            LlmUsageProperties properties,
            Clock clock,
            TransactionTemplate transactionTemplate,
            CleanupRuns runs) {
        this.repository = repository;
        this.places = places;
        this.properties = properties;
        this.clock = clock;
        this.pass = new BoundedBatchPass(clock);
        this.transactionTemplate = transactionTemplate;
        this.cleanup = runs.cleanup("llm_usage_retention");
    }

    /**
     * {@code lockAtMostFor} must stay above {@link BoundedBatchPass#DEFAULT_BUDGET}, or a second replica
     * joins the pass.
     */
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 15 4 * * *")
    @SchedulerLock(name = "llm-usage-retention-sweep", lockAtMostFor = "PT20M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** @return the number of ledger rows this pass deleted */
    public long sweepNow() {
        var deleted = new AtomicLong();
        var truncated = new AtomicBoolean();
        try {
            places.visit(workspaceId -> {
                BoundedBatchPass.Result result = deleteExpiredInBatches(workspaceId);
                deleted.addAndGet(result.affected());
                if (result.truncated()) truncated.set(true);
            });
            // A truncated pass leaves expired personal data in place, which is why it is not a success.
            cleanup.ended(deleted.get(), !truncated.get());
            return deleted.get();
        } catch (RuntimeException e) {
            cleanup.failed(deleted.get());
            throw e;
        }
    }

    private BoundedBatchPass.Result deleteExpiredInBatches(@Nullable Long workspaceId) {
        Instant cutoff = clock.instant().minus(properties.retention());
        BoundedBatchPass.Result result = pass.run(log, "LLM usage", () -> {
            Integer deleted = transactionTemplate.execute(
                    status -> repository.deleteExpired(workspaceId, cutoff, pass.batchSize()));
            return deleted != null ? deleted : 0;
        });
        if (result.affected() > 0) {
            log.info("Retention: deleted {} llm_usage_event row(s) occurring before {}", result.affected(), cutoff);
        }
        return result;
    }
}
