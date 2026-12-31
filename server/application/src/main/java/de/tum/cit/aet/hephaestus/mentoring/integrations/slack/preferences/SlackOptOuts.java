package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.ConnectionChannelService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Show the choices of the connected team. A Slack user ID can name someone else in another team. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackOptOuts {
    private final ConnectionChannelService channels;
    private final MessageTeams teams;
    private final SlackParticipantConsentRepository consents;
    private final SlackParticipantConsentGate gate;
    private final SlackConversationIdentityResolver identities;

    @Transactional(readOnly = true)
    public List<SlackOptOutDTO> list(long workspaceId, long connectionId) {
        channels.requireSlackConnection(workspaceId, connectionId);
        return list(
                workspaceId,
                teams.findActive(workspaceId)
                        .filter(team -> team.connection().connectionId() == connectionId)
                        .orElse(null));
    }

    @Transactional(readOnly = true)
    public List<SlackOptOutDTO> list(long workspaceId) {
        return list(workspaceId, teams.findActive(workspaceId).orElse(null));
    }

    private List<SlackOptOutDTO> list(long workspaceId, @Nullable MessageTeam active) {
        if (active == null || active.teamId().isBlank()) return List.of();
        String team = active.teamId();
        return consents
                .findByWorkspaceIdAndSlackTeamIdAndIngestionOptedOutTrueOrderByDecidedAtDesc(workspaceId, team)
                .stream()
                .filter(consent -> !gate.isErased(team, consent.getSlackUserId()))
                .map(consent -> new SlackOptOutDTO(
                        consent.getSlackUserId(), name(team, consent.getSlackUserId()), consent.getDecidedAt()))
                .toList();
    }

    private @Nullable String name(String teamId, String slackUserId) {
        return identities
                .resolveLinkHolderAccountId(teamId, slackUserId)
                .flatMap(identities::displayName)
                .orElse(null);
    }
}
