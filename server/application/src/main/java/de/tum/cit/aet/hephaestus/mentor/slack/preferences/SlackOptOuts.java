package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who opted out of Slack message use in a workspace, as its admins read it. A stored choice names no team, and it stays
 * when the workspace connects to another team. The same Slack user ID can be another person there. So a choice has a name
 * only while the workspace has had one team, and an erasure in any of its teams leaves the choice out.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackOptOuts {
    private final MessageTeams teams;
    private final MessageHistory history;
    private final SlackParticipantConsentRepository consents;
    private final SlackParticipantConsentGate gate;
    private final SlackConversationIdentityResolver identities;

    @Transactional(readOnly = true)
    public List<SlackOptOutDTO> list(long workspaceId) {
        if (teams.findActive(workspaceId).isEmpty()) return List.of();
        var ever = history.findTeamIds(workspaceId);
        return consents.findByWorkspaceIdAndIngestionOptedOutTrueOrderByDecidedAtDesc(workspaceId).stream()
                .filter(consent -> ever.stream().noneMatch(team -> gate.isErased(team, consent.getSlackUserId())))
                .map(consent -> new SlackOptOutDTO(
                        consent.getSlackUserId(),
                        ever.size() == 1 ? name(ever.iterator().next(), consent.getSlackUserId()) : null,
                        consent.getDecidedAt()))
                .toList();
    }

    private @Nullable String name(String teamId, String slackUserId) {
        return identities
                .resolveLinkHolderAccountId(teamId, slackUserId)
                .flatMap(identities::displayName)
                .orElse(null);
    }
}
