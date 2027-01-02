package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncSourceRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService.SlackChannelActivatedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannelSyncRequest {
    private final MessageTeams teams;
    private final SlackMonitoredChannelRepository channels;
    private final SyncSourceRequests runs;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void onChannelConsentActivated(SlackChannelActivatedEvent event) {
        long workspaceId = event.workspaceId();
        try {
            teams.findUse(workspaceId)
                    .allowed()
                    .filter(team -> channels.findByWorkspaceIdAndSlackChannelId(workspaceId, event.slackChannelId())
                            .filter(channel -> channel.getId() == event.channelRowId()
                                    && team.teamId().equals(channel.getSlackTeamId()))
                            .isPresent())
                    .ifPresent(team -> runs.sourceAdded(team.ref()));
        } catch (RuntimeException e) {
            // Consent has committed. The timer finds the channel even when the lookup failed.
            log.warn(
                    "Slack sync request deferred for workspaceId={}, failure={}",
                    workspaceId,
                    e.getClass().getSimpleName());
        }
    }
}
