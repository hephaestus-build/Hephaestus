package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadCandidateSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.SweepRowFailures;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationClockStep;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(value = "hephaestus.integration.slack.channel-messages.enabled", matchIfMissing = true)
@ConditionalOnBooleanProperty("hephaestus.integration.slack.enabled")
public class SlackThreadEventScheduler {
    private static final Logger log = LoggerFactory.getLogger(SlackThreadEventScheduler.class);
    private static final int MIN_TURNS = 4;
    private static final int MIN_GROWTH = 2;
    private static final Duration QUIESCENCE = Duration.ofMinutes(10);
    private final Workspaces directory;
    private final SlackThreadCandidateSource candidates;
    private final WorkspaceLocks workspaces;
    private final ConnectionLocks connections;
    private final SlackChannelLocks channels;
    private final ThreadItemSource source;
    private final ItemIndexService items;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public SlackThreadEventScheduler(
            Workspaces directory,
            SlackThreadCandidateSource candidates,
            WorkspaceLocks workspaces,
            ConnectionLocks connections,
            SlackChannelLocks channels,
            ThreadItemSource source,
            ItemIndexService items,
            TransactionTemplate transactions,
            Clock clock) {
        this.directory = directory;
        this.candidates = candidates;
        this.workspaces = workspaces;
        this.connections = connections;
        this.channels = channels;
        this.source = source;
        this.items = items;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Bean
    @ConditionalOnEvaluation
    static EvaluationClockStep slackThreadClockStep(ObjectProvider<SlackThreadEventScheduler> schedule) {
        return instant -> schedule.getObject().sweepNow();
    }

    @OrganizationJob
    @Scheduled(cron = "0 */5 * * * *")
    @SchedulerLock(name = "conversation-thread-review", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    @WorkspaceAgnostic("Visits each workspace of the organization and binds it")
    public void sweep() {
        sweepNow();
    }

    @WorkspaceAgnostic("Visits each workspace of the organization and binds it")
    public long sweepNow() {
        Instant now = clock.instant();
        long offered = 0;
        for (long workspace : directory.idsOfOrganization())
            offered += OrganizationJobs.workspace(workspace).call(() -> offerSettled(workspace, now));
        return offered;
    }

    private long offerSettled(long workspace, Instant now) {
        long offered = 0;
        for (var candidate : candidates.settledCandidates(workspace, MIN_TURNS)) {
            try {
                Long connectionId = candidate.connectionId();
                if (connectionId == null) continue;
                Long last = SlackTs.toEpochMicros(candidate.lastTs());
                if (last == null || Instant.EPOCH.plus(last, ChronoUnit.MICROS).isAfter(now.minus(QUIESCENCE)))
                    continue;
                if (candidates.liveTurnCount(
                                        candidate.workspaceId(),
                                        candidate.teamId(),
                                        candidate.channelId(),
                                        candidate.threadTs())
                                < MIN_TURNS
                        || candidates.liveTurnCountSince(
                                        candidate.workspaceId(),
                                        candidate.teamId(),
                                        candidate.channelId(),
                                        candidate.threadTs(),
                                        candidate.lastReviewedTs())
                                < MIN_GROWTH) continue;
                Boolean recorded = transactions.execute(status -> {
                    // Resolve the item only after the erasure and channel locks exclude a concurrent
                    // withdrawal.
                    workspaces.holdForErasure(List.of(candidate.workspaceId()));
                    if (!connections.shareActive(candidate.workspaceId(), connectionId)
                            || channels.hold(candidate.workspaceId(), candidate.channelId())
                                    .isEmpty()) return false;
                    var current = candidates.itemId(candidate.workspaceId(), candidate.threadId());
                    if (current.isEmpty()) return false;
                    var item = new ItemRef(candidate.workspaceId(), current.get(), ThreadEvents.THREAD, connectionId);
                    ItemSnapshot pinned;
                    try {
                        pinned = source.pin(item, null);
                    } catch (ItemCaptureException unavailable) {
                        status.setRollbackOnly();
                        return false;
                    }
                    items.record(new ItemEventInput(
                            candidate.workspaceId(),
                            item.itemId(),
                            EventType.SETTLED,
                            pinned.version().value(),
                            null,
                            FoundBy.SYNC,
                            null,
                            null));
                    return true;
                });
                if (Boolean.TRUE.equals(recorded)) offered++;
            } catch (RuntimeException failure) {
                SweepRowFailures.skipUnlessTransient(
                        log, "conversation-thread-review", candidate.workspaceId(), candidate.threadId(), failure);
            }
        }
        return offered;
    }
}
