package de.tum.cit.aet.hephaestus.mentor.integrations.slack.sync;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackChannelMemberService;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackLinkedPeople;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Reads who is in each channel that was told so. The events keep the list current, and this pass repairs what they
 * missed. A channel that Slack does not answer for completely keeps its earlier list.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannelMemberSync {
    private static final Logger log = LoggerFactory.getLogger(SlackChannelMemberSync.class);

    private final SlackSyncWrites writes;
    private final SlackMonitoredChannelRepository channels;
    private final SlackMessageService slack;
    private final SlackChannelMemberService members;
    private final SlackLinkedPeople people;
    private final TransactionOperations transactions;

    public void readWorkspace(WorkspaceConnectionRef ref, BooleanSupplier cancelled) {
        var grant = slack.connection(ref.workspaceId())
                .filter(active -> active.connectionId() == ref.connectionId()
                        && active.teamId().equals(ref.providerAccountId()))
                .orElse(null);
        if (grant == null) return;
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
        var found = SlackMemberPages.read(slack, grant, channel.getSlackChannelId(), cancelled);
        if (found == null) return;
        transactions.executeWithoutResult(status -> {
            var linked = people.hold(channel.getSlackTeamId(), found);
            writes.write(channel, () -> members.store(channel, linked, askedAt));
        });
    }
}
