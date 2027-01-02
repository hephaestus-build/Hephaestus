package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.ConversationLookup;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Nightly {@code conversations.info} pass over every non-REVOKED monitored channel: heals stale names and pauses an
 * ACTIVE channel Slack says we can no longer read (archived, deleted, or the bot is not a member). The lifecycle
 * event handlers cover these live; this pass is the reconciliation net for events dropped during an outage.
 *
 * <p>Only DEFINITIVE signals transition consent state — {@code is_archived}, {@code channel_not_found}, or
 * {@code is_member == false}. Transport failures and other errors skip the channel: pausing a healthy channel on a
 * network blip would mislead the admin in the opposite direction. Pause, never revoke — an accidental kick must not
 * destroy consented history.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelMetadataRefresher {

    private static final Logger log = LoggerFactory.getLogger(SlackChannelMetadataRefresher.class);

    private final SlackSyncWrites writes;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackMessageService slackMessageService;
    private final SlackChannelConsentService consentService;

    public SlackChannelMetadataRefresher(
            SlackSyncWrites writes,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackMessageService slackMessageService,
            SlackChannelConsentService consentService) {
        this.writes = writes;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.slackMessageService = slackMessageService;
        this.consentService = consentService;
    }

    /**
     * Refresh one workspace's channel metadata, checking {@code cancelled} before each channel.
     *
     * <p>The check is per channel because each channel costs one {@code conversations.info} round trip: a
     * workspace with a few hundred allow-listed channels otherwise keeps calling Slack for minutes after the
     * admin pressed Cancel, and the pass runs <em>before</em> the history sync (which already honors the
     * handle), so the cancel appeared to do nothing at all. Aborting here is safe at any point: every channel
     * is refreshed independently and nothing is inferred from absence, so a partial pass is simply a smaller
     * pass — the next one repeats it.
     *
     * @return the number of channels actually checked (fewer than the workspace's total when cancelled)
     */
    public int refreshWorkspace(WorkspaceConnectionRef ref, @Nullable Instant startedAt, BooleanSupplier cancelled) {
        long workspaceId = ref.workspaceId();
        List<SlackMonitoredChannel> channels =
                monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(workspaceId, ConsentState.REVOKED);
        int checked = 0;
        for (SlackMonitoredChannel channel : channels) {
            if (!Long.valueOf(ref.connectionId()).equals(channel.getConnectionId())
                    || !channel.getSlackTeamId().equals(ref.providerAccountId())) continue;
            Instant read = channel.getHistorySyncedAt();
            if (startedAt != null && read != null && !read.isBefore(startedAt)) continue;
            if (cancelled.getAsBoolean()) {
                log.info(
                        "slack.sync: metadata refresh cancelled for workspaceId={} after {} of {} channel(s)",
                        workspaceId,
                        checked,
                        channels.size());
                return checked;
            }
            if (channel.getConsentState() == ConsentState.ACTIVE && !writes.stillActive(channel)) continue;
            checked++;
            try {
                refreshChannel(ref, channel, cancelled);
            } catch (ConnectionEndedException | SyncRunLostException stop) {
                throw stop;
            } catch (SlackSyncWrites.Changed changed) {
                // The next read uses the new state.
            } catch (RuntimeException e) {
                log.warn(
                        "slack.sync: metadata refresh failed for workspaceId={} channelId={}: {}",
                        workspaceId,
                        channel.getSlackChannelId(),
                        e.toString());
            }
        }
        return checked;
    }

    private void refreshChannel(WorkspaceConnectionRef ref, SlackMonitoredChannel channel, BooleanSupplier cancelled) {
        long workspaceId = ref.workspaceId();
        String channelId = channel.getSlackChannelId();
        // An admin can ask for the channel again while Slack answers, and the answer does not describe that later time.
        Instant askedAt = Instant.now();
        ConversationLookup lookup = slackMessageService.lookupConversationDetailed(workspaceId, channelId);
        if (cancelled.getAsBoolean()) return;
        if (lookup instanceof ConversationLookup.Unavailable) return;
        writes.write(channel, () -> apply(workspaceId, channel, askedAt, lookup));
    }

    private void apply(long workspaceId, SlackMonitoredChannel channel, Instant askedAt, ConversationLookup lookup) {
        String channelId = channel.getSlackChannelId();
        switch (lookup) {
            case ConversationLookup.Found(var info) -> {
                if (info.channelName() != null && !Objects.equals(info.channelName(), channel.getChannelName())) {
                    consentService.renameChannel(workspaceId, channelId, info.channelName(), EventSteps.untracked());
                }
                if (info.archived() != (channel.getArchivedAt() != null))
                    consentService.recordArchived(workspaceId, channelId, info.archived() ? askedAt : null);
                if (channel.getConsentState() != ConsentState.ACTIVE) return;
                if (info.archived()) {
                    consentService.pauseForPlatformEvent(
                            workspaceId,
                            channelId,
                            askedAt,
                            PauseReason.ARCHIVED,
                            "The sync found that the channel is archived.",
                            EventSteps.untracked());
                } else if (!info.member()) {
                    consentService.pauseForPlatformEvent(
                            workspaceId,
                            channelId,
                            askedAt,
                            PauseReason.APP_REMOVED,
                            "The sync found that the bot was removed from the channel.",
                            EventSteps.untracked());
                }
            }
            case ConversationLookup.NotFound(var ignored) -> {
                if (channel.getConsentState() != ConsentState.ACTIVE) return;
                consentService.pauseForPlatformEvent(
                        workspaceId,
                        channelId,
                        askedAt,
                        PauseReason.NOT_FOUND,
                        "The sync found that the channel no longer exists.",
                        EventSteps.untracked());
            }
            case ConversationLookup.Unavailable ignored -> {}
        }
    }
}
