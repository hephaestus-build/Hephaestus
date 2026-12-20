package de.tum.cit.aet.hephaestus.operations.conversation.support;

import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics.Job;
import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics.Outcome;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes a support share {@link #RETENTION} after it ended (#5275). Until then it stays in the person's list as their
 * record of who read it. Each batch commits on its own, so a failure keeps the batches before it.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("A support share belongs to its person and its one recipient, not to a workspace")
class SupportShareRetentionSweeper {
    private static final Logger log = LoggerFactory.getLogger(SupportShareRetentionSweeper.class);

    /** How long an ended share stays in its person's list. */
    static final Duration RETENTION = Duration.ofDays(90);

    /** The shares that one batch deletes at most. */
    static final int BATCH = 500;

    /** A run starts no batch after this, so it ends inside its lock. */
    static final Duration BUDGET = Duration.ofMinutes(4);

    private final SupportShareRepository shares;
    private final PrivacyJobMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate transaction;

    SupportShareRetentionSweeper(
            SupportShareRepository shares,
            PrivacyJobMetrics metrics,
            Clock clock,
            PlatformTransactionManager transactions) {
        this.shares = shares;
        this.metrics = metrics;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(30);
    }

    @Scheduled(cron = "0 20 * * * *")
    @SchedulerLock(name = "support-share-retention", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        Instant deadline = clock.instant().plus(BUDGET);
        Instant cutoff = clock.instant().minus(RETENTION);
        int deleted = 0;
        try {
            int batch;
            do {
                batch = Objects.requireNonNull(transaction.execute(status -> shares.deleteEndedBefore(cutoff, BATCH)));
                deleted += batch;
            } while (batch == BATCH && clock.instant().isBefore(deadline));
            // A full last batch means that ended shares may remain for the next run.
            metrics.record(Job.SUPPORT_SHARE_RETENTION, batch == BATCH ? Outcome.INCOMPLETE : Outcome.SUCCESS);
            metrics.recordAffected(Job.SUPPORT_SHARE_RETENTION, deleted);
            if (deleted > 0) log.info("support.share.retention: deleted {} ended support share(s)", deleted);
        } catch (RuntimeException e) {
            metrics.recordAffected(Job.SUPPORT_SHARE_RETENTION, deleted);
            metrics.record(Job.SUPPORT_SHARE_RETENTION, Outcome.FAILURE);
            throw e;
        }
    }
}
