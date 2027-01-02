package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.events;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackChannelMemberService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Just-in-time consent transparency for a member who joins an <em>already-active</em> monitored channel.
 *
 * <p>The one-time activation announcement ({@code SlackChannelConsentService}) reaches only the members present when
 * a channel is turned on; a person who joins afterwards would be ingested with no notice. This handler closes that
 * gap: on a {@code member_joined_channel} event it posts an EPHEMERAL notice, visible only to the joiner, carrying
 * the same plain-language copy and one-click opt-out as the announcement — the ICO "ongoing + just-in-time"
 * transparency expectation (tell people at the moment their data starts being used).
 *
 * <p>It fires only for a real member joining an actively-ingested channel: a join into a non-{@code ACTIVE} or
 * non-allow-listed channel discloses nothing because nothing is being read, and the bot's own self-join (the app
 * being added to a channel) never posts a notice — it registers the channel as {@code PENDING} instead.
 * Best-effort throughout: a Slack-side failure is logged and swallowed — a dropped notice blocks nothing and
 * ingestion is unaffected.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelJoinNoticeHandler {

    private static final Logger log = LoggerFactory.getLogger(SlackChannelJoinNoticeHandler.class);

    private final SlackChannelConsentGate consentGate;
    private final SlackParticipantConsentGate participantConsentGate;
    private final MessageTeams teams;
    private final SlackInteractiveReplyAdapter replies;
    private final SlackChannelConsentService consentService;
    private final SlackChannelMemberService members;

    public SlackChannelJoinNoticeHandler(
            SlackChannelConsentGate consentGate,
            SlackParticipantConsentGate participantConsentGate,
            MessageTeams teams,
            SlackInteractiveReplyAdapter replies,
            SlackChannelConsentService consentService,
            SlackChannelMemberService members) {
        this.consentGate = consentGate;
        this.participantConsentGate = participantConsentGate;
        this.teams = teams;
        this.replies = replies;
        this.consentService = consentService;
        this.members = members;
    }

    /**
     * Handle a {@code member_joined_channel} event: post the just-in-time consent notice iff the joiner is a real
     * member of an actively-ingested channel, and keep the joiner as a member of a channel that was told so.
     *
     * @param teamId        the Slack {@code T…} workspace id from the verified event envelope
     * @param event         the inner {@code member_joined_channel} event ({@code user} = joiner, {@code channel} = channel)
     * @param noticeAllowed whether the time-sensitive ephemeral notice may still be posted (false on a stale
     *                      redelivery); the bot-self-join registration is durable and applies regardless
     */
    public void onMemberJoined(
            Receiver receiver, String teamId, JsonNode event, boolean noticeAllowed, EventSteps attempt) {
        String channelId = event.path("channel").asString("");
        String joinerUserId = event.path("user").asString("");
        if (channelId.isBlank() || joinerUserId.isBlank()) {
            return;
        }
        long workspaceId = receiver.workspaceId();
        var team = teams.findActive(workspaceId)
                .filter(t -> t.teamId().equals(teamId) && t.connection().connectionId() == receiver.connectionId())
                .orElse(null);
        if (team == null) return;
        if (attempt.completed("slack.channel.register." + workspaceId + "." + channelId)) return;

        // Adding the app to a channel is Slack-native discovery. Register PENDING only; an admin still has to
        // activate the channel before anything is read.
        if (joinerUserId.equals(team.botUserId())) {
            consentService.register(workspaceId, channelId, null, attempt);
            return;
        }

        members.onJoined(workspaceId, teamId, event);

        if (!noticeAllowed) {
            return;
        }
        // Only disclose where we are actually reading.
        if (!consentGate.ingestAllowed(workspaceId, teamId, channelId)) {
            return;
        }
        if (!participantConsentGate.ingestionAllowed(workspaceId, teamId, joinerUserId)) {
            return;
        }

        boolean told = consentService.readersTold(workspaceId, channelId);
        try {
            replies.sendEphemeralForWorkspace(
                    workspaceId,
                    channelId,
                    joinerUserId,
                    SlackConsentBlocks.lateJoinNotice(told),
                    SlackConsentBlocks.lateJoinFallbackText(told));
        } catch (SlackSendException e) {
            log.warn(
                    "Slack join consent notice failed to post: workspaceId={}, channelId={}, error={}",
                    workspaceId,
                    channelId,
                    e.slackError());
        }
    }
}
