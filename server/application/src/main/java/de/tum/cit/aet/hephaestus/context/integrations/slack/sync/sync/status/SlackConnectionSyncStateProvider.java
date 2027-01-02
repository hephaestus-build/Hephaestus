package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository.ChannelMessages;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Read-only Slack sync state built without vendor API calls. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConnectionSyncStateProvider implements ConnectionSyncStateProvider {

    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackMessageRepository messageRepository;
    private final SlackSyncProperties properties;
    private final SlackCalls calls;
    private final Clock clock;

    public SlackConnectionSyncStateProvider(
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackMessageRepository messageRepository,
            SlackSyncProperties properties,
            SlackCalls calls,
            Clock clock) {
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.messageRepository = messageRepository;
        this.properties = properties;
        this.calls = calls;
        this.clock = clock;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public @Nullable Duration syncInterval() {
        return CronSchedules.interval(properties.cron(), clock);
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        // webhookRegistered is null — "not tracked" — and not a derived TRUE. Every other integration
        // reports a check: GitHub the App installation (null for a PAT, which has no webhook of
        // ours), GitLab its stored hooks, Outline its stored subscription. Slack has no
        // equivalent fact to report: Events API subscriptions are declared once in the app manifest at
        // the *app* level, not created per installation, so no per-connection subscription id exists —
        // `SlackConfig` stores none, and there is no per-workspace API to ask. Reading TRUE off the
        // connection merely being ACTIVE restated "the install exists" in a column the admin reads as
        // "deliveries are wired up", which is a different claim and one we cannot make.
        Boolean webhookRegistered = null;

        // Slack counts by team, and it only ever names a wait, so there is no remaining count to show.
        String team = ref.providerAccountId();
        RateLimitSnapshot rateLimit =
                team == null ? null : calls.latestLimit(team).orElse(null);

        return new ConnectionSyncDetails(
                webhookRegistered,
                CronSchedules.nextRun(properties.cron(), clock),
                syncInterval(),
                rateLimit,
                null,
                false);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        String team = ref.providerAccountId();
        if (team == null) return List.of();
        var messages = messageRepository.countByChannel(ref.workspaceId(), team).stream()
                .collect(Collectors.toMap(ChannelMessages::getChannelId, ChannelMessages::getMessages));
        return monitoredChannelRepository
                .findByWorkspaceIdAndConsentStateNot(ref.workspaceId(), ConsentState.REVOKED)
                .stream()
                .filter(channel -> channel.getSlackTeamId().equals(team))
                .map(channel -> toResourceState(channel, messages.getOrDefault(channel.getSlackChannelId(), 0L)))
                .toList();
    }

    private static SyncResourceState toResourceState(SlackMonitoredChannel channel, long messages) {
        String name = channel.getChannelName() != null ? channel.getChannelName() : channel.getSlackChannelId();
        Instant lastSyncedAt = SlackTs.toInstant(channel.getLastHistorySyncedTs());
        return new SyncResourceState(
                Long.toString(channel.getId()),
                channel.getSlackChannelId(),
                name,
                SyncResourceState.Type.CHANNEL,
                channel.getConsentState().name(),
                lastSyncedAt,
                messages,
                List.of(new SyncResourceCount(SyncResourceCount.KEY_MESSAGES, "Messages", messages, lastSyncedAt)),
                null,
                channel.getLastSyncError(),
                null,
                null);
    }
}
