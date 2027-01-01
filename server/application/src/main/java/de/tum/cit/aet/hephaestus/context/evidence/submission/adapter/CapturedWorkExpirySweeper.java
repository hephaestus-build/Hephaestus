package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Hourly sweep that deletes each captured version past its expiry date, and its work with the last one (ADR 0165). The
 * owner function {@code person_row_sweep} deletes one bounded batch in each call, which commits on its own. A run calls
 * again while a batch is full, for at most {@link #BUDGET}; the next run deletes what it left or skipped.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Expiry deletes the due versions of every workspace")
class CapturedWorkExpirySweeper {
    private static final Logger log = LoggerFactory.getLogger(CapturedWorkExpirySweeper.class);

    /** The versions that one call of the owner function deletes at most: its {@code LIMIT}. */
    static final int BATCH = 20;

    /** A run starts no batch after this, so it normally ends inside {@code lockAtMostFor}. */
    static final Duration BUDGET = Duration.ofMinutes(4);

    private final CapturedVersionRepository versions;
    private final CleanupRuns.Cleanup cleanup;
    private final Clock clock;

    CapturedWorkExpirySweeper(CapturedVersionRepository versions, CleanupRuns runs, Clock clock) {
        this.versions = versions;
        this.cleanup = runs.cleanup("captured_work_expiry");
        this.clock = clock;
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 25 * * * *")
    @SchedulerLock(name = "captured-work-expiry-sweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One run without the scheduler lock, for a test that drives it. */
    void sweepNow() {
        Instant deadline = clock.instant().plus(BUDGET);
        int deleted = 0;
        try {
            int batch;
            do {
                batch = versions.deleteDue();
                deleted += batch;
            } while (batch == BATCH && clock.instant().isBefore(deadline));
            // A full last batch means that due versions may remain for the next run.
            cleanup.ended(deleted, batch < BATCH);
            if (deleted > 0) log.info("captured.expiry: deleted {} version(s) past their expiry date", deleted);
        } catch (RuntimeException e) {
            cleanup.failed(deleted);
            throw e;
        }
    }
}
