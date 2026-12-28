package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Who opted out of Slack message use in a workspace, as its admins read it. It leaves out an erased person. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackOptOuts {
    private final MessageTeams teams;
    private final SlackParticipantConsentRepository consents;
    private final SlackParticipantConsentGate gate;
    private final SlackConversationIdentityResolver identities;

    @Transactional(readOnly = true)
    public List<SlackOptOutDTO> list(long workspaceId) {
        var team = teams.findActive(workspaceId);
        if (team.isEmpty()) return List.of();
        String teamId = team.get().teamId();
        return consents.findByWorkspaceIdAndIngestionOptedOutTrueOrderByDecidedAtDesc(workspaceId).stream()
                .filter(consent -> !gate.isErased(teamId, consent.getSlackUserId()))
                .map(consent -> new SlackOptOutDTO(
                        consent.getSlackUserId(),
                        identities
                                .resolveLinkHolderAccountId(teamId, consent.getSlackUserId())
                                .flatMap(identities::displayName)
                                .orElse(null),
                        consent.getDecidedAt()))
                .toList();
    }
}
