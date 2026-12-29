package de.tum.cit.aet.hephaestus.mentor.slack.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.sync.status.SlackIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Nightly Slack reconciliation, the Slack counterpart of the SCM data-sync schedulers: refresh channel metadata
 * (names, archived/kicked detection), then replay {@code conversations.history} for ACTIVE channels through the
 * consent-gated ingest stack ({@link SlackChannelHistorySyncService}). Workspaces run sequentially — unlike the SCM
 * sync there is no per-workspace fan-out benefit, because the clamped history methods are paced to ~1 request/minute
 * per workspace token anyway and the whole run is bounded by per-workspace request budgets.
 *
 * <p>{@link WorkspaceAgnostic} because the workspace enumeration is inherently fleet-wide (unscoped native query);
 * everything after enumeration is workspace-scoped. Locked cross-pod like the retention sweeper.
 */
@ConditionalOnServerRole
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@WorkspaceAgnostic("Fleet-wide nightly Slack reconciliation; enumerates workspaces before scoping to each")
public class SlackDataSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(SlackDataSyncScheduler.class);

    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackChannelMetadataRefresher metadataRefresher;
    private final SlackChannelHistorySyncService historySyncService;
    private final MessageTeams connections;
    private final SyncJobService syncJobService;
    private final SlackSyncProperties properties;
    private final AgentRuns runs;
    private final Executor activationSyncs;

    /**
     * A first history read sleeps between its requests for as long as hours, so it must not take a thread of the shared
     * pool. One thread, because Slack limits the history requests of the whole app.
     */
    @Autowired
    public SlackDataSyncScheduler(
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelMetadataRefresher metadataRefresher,
            SlackChannelHistorySyncService historySyncService,
            MessageTeams connections,
            SyncJobService syncJobService,
            SlackSyncProperties properties,
            AgentRuns runs) {
        this(
                monitoredChannelRepository,
                metadataRefresher,
                historySyncService,
                connections,
                syncJobService,
                properties,
                runs,
                Executors.newSingleThreadExecutor(Thread.ofPlatform()
                        .name("slack-activation-sync")
                        .daemon()
                        .factory()));
    }

    SlackDataSyncScheduler(
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelMetadataRefresher metadataRefresher,
            SlackChannelHistorySyncService historySyncService,
            MessageTeams connections,
            SyncJobService syncJobService,
            SlackSyncProperties properties,
            AgentRuns runs,
            Executor activationSyncs) {
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.metadataRefresher = metadataRefresher;
        this.historySyncService = historySyncService;
        this.connections = connections;
        this.syncJobService = syncJobService;
        this.properties = properties;
        this.runs = runs;
        this.activationSyncs = activationSyncs;
    }

    /** The nightly pass reads what a stopped or still queued first read left. */
    @PreDestroy
    void stopActivationSyncs() {
        if (activationSyncs instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }

    @Scheduled(cron = "${hephaestus.integration.slack.sync.cron}")
    @SchedulerLock(name = "slack-data-sync", lockAtMostFor = "PT4H", lockAtLeastFor = "PT1M")
    public void syncDataCron() {
        List<Long> workspaceIds = monitoredChannelRepository.findDistinctWorkspaceIdsByConsentState("ACTIVE");
        if (workspaceIds.isEmpty()) {
            return;
        }
        log.info("slack.sync: starting nightly reconciliation for {} workspace(s)", workspaceIds.size());
        int failed = 0;
        for (Long workspaceId : workspaceIds) {
            try {
                syncWorkspaceRecordingJob(workspaceId);
            } catch (SyncJobConflictException e) {
                // Another sync (manual trigger, or a previous tick that hasn't finished) already holds the
                // one-active-job slot for this connection — skip this tick rather than treat it as a failure.
                log.info("slack.sync: workspace {} already has an active sync job, skipping tick", workspaceId);
            } catch (RuntimeException e) {
                failed++;
                log.warn("slack.sync: workspace {} failed: {}", workspaceId, e.toString());
            }
        }
        log.info("slack.sync: nightly reconciliation done: workspaces={}, failed={}", workspaceIds.size(), failed);
    }

    /**
     * Wraps one workspace's nightly reconciliation in the shared {@link SyncJobService} template
     * so it shows up in job history — but only when the workspace has an ACTIVE Slack
     * connection to record it against. A workspace whose channels are still {@code ACTIVE} in the
     * allow-list table but whose Connection already left ACTIVE (uninstall race — the normal window
     * {@link #syncWorkspaceNow}'s own guard covers) is skipped here without ever touching Slack,
     * unrecorded, since there is no Connection row to attach a {@code SyncJob} to.
     */
    private void syncWorkspaceRecordingJob(long workspaceId) {
        var connection = activeBinding(workspaceId);
        if (connection.isEmpty()) {
            log.debug(
                    "slack.sync: workspaceId={} has no ACTIVE Slack connection — skipping tick (unrecorded)",
                    workspaceId);
            return;
        }
        syncJobService.run(
                new SyncJobRequest(
                        workspaceId,
                        connection.get().connectionId(),
                        IntegrationKind.SLACK,
                        SyncJobType.RECONCILIATION,
                        SyncJobTrigger.SCHEDULED,
                        null),
                handle -> {
                    SlackChannelHistorySyncService.WorkspaceSyncSummary summary =
                            syncWorkspaceNow(connection.get(), handle);
                    // Same reporting as the manual runner — a scheduled reconcile and a hand-triggered one
                    // are the same work, so they must not tell the admin different stories about it.
                    handle.progress(
                            summary.synced() + summary.skipped(),
                            summary.channels(),
                            SlackIntegrationSyncRunner.progressDetail(summary));
                    if (summary.failed() > 0 || summary.budgetExhausted()) {
                        handle.reportWarnings();
                    }
                    if (handle.isCancellationRequested()) {
                        handle.reportCancelled();
                    }
                });
    }

    /** Dispatch rechecks each source in the workspace before it starts a sandbox. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onChannelResumed(SlackChannelConsentService.SlackChannelActivatedEvent event) {
        if (event.resumed()) runs.releaseHolds(event.workspaceId(), AgentRunHold.SOURCE_PAUSED);
    }

    /**
     * Kicks the newly consented channel's first history sync once {@link SlackChannelConsentService}'s
     * transaction has committed — the Slack counterpart of Outline's add-resource kick, and the reason a
     * freshly consented channel no longer waits up to 24h for the {@code 0 0 4 * * *} tick to notice it.
     *
     * <p>After commit, and off the request thread, for the same two reasons Outline's is: the async pass must
     * be guaranteed to read the ACTIVE row it is meant to converge (called inline it would still see the
     * pre-transition state and no-op), and the admin's PATCH must not block on Slack round trips.
     *
     * <p>Unguarded against pile-up, like Outline's: {@link SlackChannelConsentService#transition} is
     * state-gated (a second PATCH to the same state is an idempotent no-op that publishes nothing), so there
     * is no double-click path that fires two kicks for one channel. A kick that fails is logged and dropped —
     * the transition itself already succeeded, and the nightly pass is the retry net.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onChannelConsentActivated(SlackChannelConsentService.SlackChannelActivatedEvent event) {
        activationSyncs.execute(() -> {
            try {
                syncChannelNow(event.workspaceId(), event.slackChannelId(), event.channelRowId());
            } catch (RuntimeException e) {
                log.warn(
                        "slack.sync: initial history sync kick failed for workspaceId={} channelId={}: {}",
                        event.workspaceId(),
                        event.slackChannelId(),
                        e.toString());
            }
        });
    }

    /**
     * Targeted single-channel history sync. Exists as a pass-through on this {@link WorkspaceAgnostic} class
     * so the executor thread — which carries no request tenancy scope — crosses the bypass hop.
     *
     * <p>Skips silently when the workspace has no ACTIVE Slack connection, for the reason
     * {@link #syncWorkspaceNow} documents: every call would fail on token resolution and spend the pacing
     * budget doing it.
     */
    public SlackChannelHistorySyncService.WorkspaceSyncSummary syncChannelNow(
            long workspaceId, String channelId, long channelRowId) {
        var binding = activeBinding(workspaceId);
        if (binding.isEmpty()) {
            log.debug(
                    "slack.sync: workspaceId={} has no ACTIVE Slack connection — skipping initial channel sync",
                    workspaceId);
            return SlackChannelHistorySyncService.WorkspaceSyncSummary.notConnected();
        }
        SlackChannelHistorySyncService.WorkspaceSyncSummary summary = historySyncService.syncChannel(
                workspaceId, channelRowId, () -> !binding.equals(activeBinding(workspaceId)));
        log.info(
                "slack.sync: initial channel sync workspaceId={} channelId={} synced={} ingested={} requests={}",
                workspaceId,
                channelId,
                summary.synced(),
                summary.ingested(),
                summary.requestsUsed());
        return summary;
    }

    /**
     * Run one workspace's reconciliation immediately (tests and operational replays).
     *
     * <p>Returns an empty summary without touching Slack when the workspace has no ACTIVE Slack connection: every
     * call would fail on token resolution anyway, and attempting them would spend the rate-limit budget (and its
     * pacing sleep) plus log one warning per channel for a workspace that simply is not connected. Monitored
     * channels normally disappear with the connection on uninstall; this covers the window in between.
     */
    public SlackChannelHistorySyncService.WorkspaceSyncSummary syncWorkspaceNow(long workspaceId) {
        return activeBinding(workspaceId)
                .map(binding -> syncWorkspaceNow(binding, null))
                .orElseGet(SlackChannelHistorySyncService.WorkspaceSyncSummary::notConnected);
    }

    private Optional<WorkspaceConnectionRef> activeBinding(long workspaceId) {
        return connections
                .findUse(workspaceId)
                .allowed()
                .filter(team -> !team.teamId().isBlank())
                .map(MessageTeam::ref);
    }

    /** The job belongs to the admitted team and connection, even if a replacement is now active. */
    public SlackChannelHistorySyncService.WorkspaceSyncSummary syncWorkspaceNow(
            WorkspaceConnectionRef binding, @Nullable SyncExecutionHandle handle) {
        long workspaceId = binding.workspaceId();
        BooleanSupplier cancelled = () -> {
            if (handle != null && handle.isCancellationRequested()) return true;
            if (activeBinding(workspaceId).filter(binding::equals).isPresent()) return false;
            if (handle != null) handle.reportWarnings();
            return true;
        };
        if (cancelled.getAsBoolean()) return SlackChannelHistorySyncService.WorkspaceSyncSummary.notConnected();
        if (properties.metadataEnabled()) {
            metadataRefresher.refreshWorkspace(
                    workspaceId, Objects.requireNonNull(binding.providerAccountId()), cancelled);
            if (cancelled.getAsBoolean()) return SlackChannelHistorySyncService.WorkspaceSyncSummary.notConnected();
        }
        SlackChannelHistorySyncService.WorkspaceSyncSummary summary =
                historySyncService.syncWorkspace(workspaceId, cancelled);
        log.info(
                "slack.sync: workspaceId={} channels={} synced={} skipped={} failed={} ingested={} requests={} budgetExhausted={}",
                workspaceId,
                summary.channels(),
                summary.synced(),
                summary.skipped(),
                summary.failed(),
                summary.ingested(),
                summary.requestsUsed(),
                summary.budgetExhausted());
        return summary;
    }
}
