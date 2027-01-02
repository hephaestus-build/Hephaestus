package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository.OptOut;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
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
    private final GitProviderRegistry providers;
    private final SlackConversationIdentityResolver identities;

    @Transactional(readOnly = true)
    public List<SlackOptOutDTO> list(long workspaceId, long connectionId) {
        channels.requireSlackConnection(workspaceId, connectionId);
        var active = teams.findActive(workspaceId)
                .filter(team -> team.connection().connectionId() == connectionId)
                .orElse(null);
        if (active == null || active.teamId().isBlank()) return List.of();
        String team = active.teamId();
        long server = providers.resolveServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        var optOuts = consents.findOptOuts(workspaceId, team, server);
        var names = identities.linkHolderNames(
                team, optOuts.stream().map(OptOut::slackUserId).toList());
        return optOuts.stream()
                .map(choice ->
                        new SlackOptOutDTO(choice.slackUserId(), names.get(choice.slackUserId()), choice.decidedAt()))
                .toList();
    }
}
