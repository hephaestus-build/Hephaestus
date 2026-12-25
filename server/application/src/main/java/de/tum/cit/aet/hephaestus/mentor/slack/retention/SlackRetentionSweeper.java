package de.tum.cit.aet.hephaestus.mentor.slack.retention;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CopyingSourceRetention;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Bounded-retention sweep for ingested Slack messages.
 *
 * <p>Enumerates every workspace that currently holds at least one {@code slack_message} row, resolves
 * that workspace's retention window (its {@link SlackStoredConnections#retentionDays(long)},
 * hard-capped at {@value #MAX_RETENTION_DAYS} days no matter how it is configured), and delegates the
 * actual delete to {@link SlackRetentionPurger} — a separate bean whose {@code REQUIRES_NEW}
 * boundary keeps each workspace's prune isolated. A failure in one workspace is logged and the sweep
 * continues.
 *
 * <p>This bean owns only scheduling, cross-pod locking, and window arithmetic. It is
 * {@link WorkspaceAgnostic} because {@link SlackMessageRepository#findDistinctWorkspaceIds()} is an
 * unscoped native query — the tenancy inspector would otherwise reject it — and because the sweep is
 * inherently cross-workspace. Scheduling is gated to the server role, and {@link SchedulerLock}
 * stops concurrent pods from both running it.
 *
 * <p>It also tells the conversation retention, as a {@link CopyingSourceRetention}, how long each workspace keeps its
 * channel messages: a conversation tool result that could have copied one goes with that window.
 */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("Pruning Slack content across all workspaces on a bounded-retention schedule")
public class SlackRetentionSweeper implements CopyingSourceRetention {

    private static final Logger log = LoggerFactory.getLogger(SlackRetentionSweeper.class);

    /** Hard privacy ceiling: Slack content is never retained beyond this many days, whatever the config says. */
    public static final int MAX_RETENTION_DAYS = 180;

    private final SlackMessageRepository slackMessageRepository;
    private final ConnectionQueries connectionQueries;
    private final ConnectionQueries.Removed removedConnections;
    private final SlackStoredConnections slackStoredConnections;
    private final SlackRetentionPurger retentionPurger;

    public SlackRetentionSweeper(
            SlackMessageRepository slackMessageRepository,
            ConnectionQueries connectionQueries,
            ConnectionQueries.Removed removedConnections,
            SlackStoredConnections slackStoredConnections,
            SlackRetentionPurger retentionPurger) {
        this.slackMessageRepository = slackMessageRepository;
        this.connectionQueries = connectionQueries;
        this.removedConnections = removedConnections;
        this.slackStoredConnections = slackStoredConnections;
        this.retentionPurger = retentionPurger;
    }

    @Scheduled(cron = "0 30 3 * * *")
    @SchedulerLock(name = "slack-retention-sweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /**
     * Run the sweep immediately across every workspace with ingested Slack messages. Exposed (rather
     * than invoked only via the cron) so callers and integration tests can drive it deterministically.
     *
     * @return the total number of {@code slack_message} rows deleted across all workspaces
     */
    public long sweepNow() {
        List<Long> workspaceIds = slackMessageRepository.findDistinctWorkspaceIds();
        long totalDeleted = 0;
        Instant now = Instant.now();
        for (Long workspaceId : workspaceIds) {
            Instant cutoff = now.minus(retentionWindow(workspaceId));
            try {
                totalDeleted += retentionPurger.purgeWorkspaceBefore(workspaceId, cutoff);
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

    /**
     * Each workspace whose conversation tool results could have copied a channel message keeps that copy at most one
     * Slack retention: a workspace with ingested messages, one whose connection lasts, or one that Slack removed and
     * whose data is not erased yet.
     */
    @Override
    public Map<Long, Duration> retentionByWorkspace() {
        Set<Long> workspaceIds = new TreeSet<>(slackMessageRepository.findDistinctWorkspaceIds());
        workspaceIds.addAll(
                connectionQueries.findWorkspaceIdsByKindAndState(IntegrationKind.SLACK, ConnectionState.ACTIVE));
        workspaceIds.addAll(removedConnections.findRemovedWorkspaceIds(IntegrationKind.SLACK));
        Map<Long, Duration> retention = new TreeMap<>();
        workspaceIds.forEach(workspaceId -> retention.put(workspaceId, retentionWindow(workspaceId)));
        return retention;
    }

    /** How long this workspace keeps its channel messages. */
    public Duration retentionWindow(long workspaceId) {
        int configured = slackStoredConnections.retentionDays(workspaceId);
        return Duration.ofDays(Math.min(configured, MAX_RETENTION_DAYS));
    }
}
