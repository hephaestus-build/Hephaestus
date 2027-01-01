package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("Pruning Slack content across all workspaces on a bounded-retention schedule")
public class SlackRetentionSweeper {

    private static final Logger log = LoggerFactory.getLogger(SlackRetentionSweeper.class);

    private final SlackMessageRepository slackMessageRepository;
    private final SlackHistory history;
    private final SlackRetentionPurger retentionPurger;

    public SlackRetentionSweeper(
            SlackMessageRepository slackMessageRepository, SlackHistory history, SlackRetentionPurger retentionPurger) {
        this.slackMessageRepository = slackMessageRepository;
        this.history = history;
        this.retentionPurger = retentionPurger;
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 30 3 * * *")
    @SchedulerLock(name = "slack-retention-sweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /**
     * Run the sweep immediately across every workspace with ingested Slack messages. Exposed (rather
     * than invoked only via the cron) so callers and integration tests can drive it deterministically.
     *
     * @return the total number of {@code slack.message} rows deleted across all workspaces
     */
    public long sweepNow() {
        List<Long> workspaceIds = slackMessageRepository.findDistinctWorkspaceIds();
        long totalDeleted = 0;
        Instant now = Instant.now();
        for (Long workspaceId : workspaceIds) {
            try {
                totalDeleted += retentionPurger.purgeWorkspaceBefore(workspaceId, history.cutoff(workspaceId, now));
            } catch (RuntimeException e) {
                // Isolate a poisoned workspace — log and keep pruning the rest.
                log.warn("slack.retention: sweep failed for workspaceId={}: {}", workspaceId, e.toString());
            }
        }
        if (totalDeleted > 0) {
            log.info("slack.retention: pruned {} message(s) across {} workspace(s)", totalDeleted, workspaceIds.size());
        }
        return totalDeleted;
    }
}
