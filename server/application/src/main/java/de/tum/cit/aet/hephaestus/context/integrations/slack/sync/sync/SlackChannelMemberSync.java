package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Reads who is in each channel that was told so. The events keep the list current, and this pass repairs what they
 * missed. A failed page leaves the list incomplete.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannelMemberSync {
    private static final Logger log = LoggerFactory.getLogger(SlackChannelMemberSync.class);

    private final SlackSyncWrites writes;
    private final SlackTeamMembers directory;
    private final SlackMonitoredChannelRepository channels;
    private final SlackMessageService slack;
    private final SlackMemberLists members;
    private final SlackMemberLists.LinkedPeople people;
    private final TransactionOperations transactions;

    public void readWorkspace(WorkspaceConnectionRef ref, BooleanSupplier cancelled) {
        var grant = slack.connection(ref.workspaceId())
                .filter(active -> active.connectionId() == ref.connectionId()
                        && active.teamId().equals(ref.providerAccountId()))
                .orElse(null);
        if (grant == null) return;
        directory.invalidate(grant);
        var team = slack.teamMembers(grant, cancelled);
        if (team.isEmpty() || cancelled.getAsBoolean()) return;
        directory.replace(grant, team);
        for (var channel : channels.findByWorkspaceIdAndConsentState(ref.workspaceId(), ConsentState.ACTIVE)) {
            if (!Long.valueOf(ref.connectionId()).equals(channel.getConnectionId())
                    || !channel.getSlackTeamId().equals(ref.providerAccountId())
                    || channel.getReadersNoticeAt() == null) continue;
            if (cancelled.getAsBoolean()) return;
            if (!writes.stillActive(channel)) continue;
            try {
                read(grant, channel, cancelled);
            } catch (ConnectionEndedException | SyncRunLostException stop) {
                throw stop;
            } catch (SlackSyncWrites.Changed changed) {
                // The next read uses the new state.
            } catch (RuntimeException e) {
                log.warn(
                        "slack.sync: member read failed for workspaceId={} channelId={}: {}",
                        ref.workspaceId(),
                        channel.getSlackChannelId(),
                        e.toString());
            }
        }
    }

    private void read(MessageGrant grant, SlackMonitoredChannel channel, BooleanSupplier cancelled) {
        // The database records when someone leaves, so its clock also dates the question.
        var askedAt = channels.databaseNow();
        var visibility = slack.channelAccess(grant, channel.getSlackChannelId());
        if (visibility != SlackMessageService.ChannelAccess.PUBLIC
                && visibility != SlackMessageService.ChannelAccess.PRIVATE) return;
        var found = SlackMemberPages.read(slack, grant, channel.getSlackChannelId(), cancelled);
        if (found == null) return;
        transactions.executeWithoutResult(status -> {
            people.hold(channel.getSlackTeamId(), found);
            writes.write(
                    channel,
                    () -> members.store(
                            channel,
                            found.stream().sorted().toList(),
                            askedAt,
                            visibility == SlackMessageService.ChannelAccess.PUBLIC));
        });
    }
}
