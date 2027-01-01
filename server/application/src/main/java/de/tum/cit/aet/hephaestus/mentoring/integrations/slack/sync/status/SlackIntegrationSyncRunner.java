package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelHistorySyncService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelHistorySyncService.WorkspaceSyncSummary;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelMemberSync;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelMetadataRefresher;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs Slack reconciliation through the consent-gated history sync. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackIntegrationSyncRunner implements IntegrationSyncRunner {

    private final SlackChannelHistorySyncService history;
    private final SlackChannelMetadataRefresher metadata;
    private final SlackChannelMemberSync members;
    private final MessageTeams teams;
    private final SlackMonitoredChannelRepository channels;
    private final SlackSyncProperties properties;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String schedule() {
        return properties.cron();
    }

    @Override
    public boolean sourcesWait(long workspaceId, long connectionId) {
        return activeTeam(workspaceId)
                .filter(team -> team.connection().connectionId() == connectionId)
                .filter(team -> channels.existsWaiting(workspaceId, connectionId, team.teamId()))
                .isPresent();
    }

    private Optional<MessageTeam> activeTeam(long workspaceId) {
        return teams.findUse(workspaceId)
                .allowed()
                .filter(team -> !team.teamId().isBlank());
    }

    @Override
    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        read(ref, handle, false);
    }

    @Override
    public void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        read(ref, handle, true);
    }

    private void read(WorkspaceConnectionRef ref, SyncExecutionHandle handle, boolean waiting) {
        long workspaceId = ref.workspaceId();
        BooleanSupplier cancelled = () -> {
            if (handle.stopsHere()) return true;
            if (activeTeam(workspaceId)
                    .map(MessageTeam::ref)
                    .filter(ref::equals)
                    .isPresent()) return false;
            handle.reportWarnings();
            return true;
        };
        if (cancelled.getAsBoolean()) return;
        if (!waiting && properties.metadataEnabled()) {
            metadata.refreshWorkspace(ref, handle.startedAt(), cancelled);
            if (cancelled.getAsBoolean()) return;
            members.readWorkspace(ref, cancelled);
            if (cancelled.getAsBoolean()) return;
        }
        WorkspaceSyncSummary summary = history.syncWorkspace(ref, cancelled, handle.startedAt(), waiting);
        handle.progress(summary.synced() + summary.skipped(), summary.channels(), progressDetail(summary));
        if (summary.failed() > 0 || summary.budgetExhausted()) {
            handle.reportWarnings();
        }
        // A pause during the last write must put the job back even when there is no next request.
        if (handle.isCancellationRequested()) handle.reportCancelled();
        else if (activeTeam(workspaceId)
                .map(MessageTeam::ref)
                .filter(ref::equals)
                .isEmpty()) handle.reportWarnings();
    }

    /**
     * The terminal summary for a Slack reconcile, in the shared progress shape.
     *
     * <p>Per-channel counters are folded into {@code currentStep} rather than exposed as their own
     * top-level keys: the UI reads {@code currentStep} and nothing else, so any other keys go
     * unrendered.
     */
    public static SyncProgress progressDetail(WorkspaceSyncSummary summary) {
        StringBuilder step = new StringBuilder();
        step.append("Synced ")
                .append(summary.synced())
                .append(" of ")
                .append(summary.channels())
                .append(summary.channels() == 1 ? " channel" : " channels");
        if (summary.ingested() > 0) {
            step.append(" · ").append(summary.ingested()).append(summary.ingested() == 1 ? " message" : " messages");
        }
        if (summary.skipped() > 0) {
            step.append(" · ").append(summary.skipped()).append(" skipped");
        }
        if (summary.failed() > 0) {
            step.append(" · ").append(summary.failed()).append(" failed");
        }
        if (summary.budgetExhausted()) {
            step.append(" · request budget used up");
        }
        return SyncProgress.ofResource(
                SyncPhase.CHANNELS, step.toString(), null, summary.synced() + summary.skipped(), summary.channels());
    }
}
