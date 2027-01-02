package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Enqueues the public-channel join in the transaction that registers the channel. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackChannelJoinActions {
    /** Joins a registered public Slack channel. The membership proves the join, and its absence that none happened. */
    public static final ActionKind KIND = ActionKind.readBack("SLACK_JOIN", "channel", RestoreScopeRule.NOT_NEEDED)
            .absenceProvesNoWrite();

    private final AgentActions actions;
    private final SlackChannelConsentEventRepository events;
    private final ObjectMapper mapper;

    public static String lane(long workspaceId, String channelId) {
        return "slack_channel:" + workspaceId + ":" + channelId;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(SlackMonitoredChannel channel, long requestId) {
        long workspace = channel.getWorkspaceId();
        Long revision = events.findLatestSetupRevision(workspace, channel.getSlackChannelId());
        String key = "slack_join:" + workspace + ":" + channel.getId() + ":" + requestId;
        actions.enqueue(ActionRequest.keyedByIdempotency(
                KIND,
                workspace,
                lane(workspace, channel.getSlackChannelId()),
                key,
                mapper.valueToTree(new SlackChannelJoin(
                        channel.getSlackChannelId(),
                        channel.getSlackTeamId(),
                        channel.getId(),
                        revision == null ? 0L : revision)),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }
}
