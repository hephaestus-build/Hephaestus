package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Each enabled integration runs one batch under the same scheduler lock. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.sync.backfill.enabled", havingValue = "true")
@WorkspaceAgnostic("Each integration iterates over its own workspaces.")
public class HistoricalBackfillScheduler {
    private final List<HistoricalBackfill> backfills;
    private final SyncSchedulerProperties syncSchedulerProperties;

    @PostConstruct
    void logInitialization() {
        log.info(
                "Historical backfill scheduler initialized: batchSize={}, rateLimitThreshold={}, intervalSeconds={}",
                syncSchedulerProperties.backfill().batchSize(),
                syncSchedulerProperties.backfill().rateLimitThreshold(),
                syncSchedulerProperties.backfill().intervalSeconds());
    }

    /**
     * Scheduled task that processes backfill operations.
     *
     * <p>This method is called automatically by Spring's task scheduler at a fixed rate.
     * Each invocation processes one batch of historical data per repository that has
     * completed initial sync but still needs backfill, respecting rate limits and cooldowns.
     *
     * <p>When all repositories have completed backfill, cycles run silently at TRACE level
     * to avoid log noise while remaining ready for new repositories.
     */
    @OrganizationJob
    @Scheduled(fixedRateString = "${hephaestus.sync.backfill.interval-seconds:60}", timeUnit = TimeUnit.SECONDS)
    @SchedulerLock(name = "historical-backfill", lockAtMostFor = "PT1H", lockAtLeastFor = "PT30S")
    public void runBackfillCycle() {
        log.trace("Starting backfill cycle");
        for (var backfill : backfills) {
            try {
                backfill.runScheduledBatch();
            } catch (Exception e) {
                log.error("Backfill cycle failed", e);
            }
        }
    }
}
