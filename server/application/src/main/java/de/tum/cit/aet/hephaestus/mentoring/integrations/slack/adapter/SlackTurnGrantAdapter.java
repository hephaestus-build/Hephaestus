package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationAudience;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackTurnGrantAdapter implements ConversationTurnContextStore.PersonalContextGrant {
    private final MessageTeams teams;
    private final SlackConversationIdentityResolver identities;
    private final PersonalContextGrants grants;

    @Override
    @Transactional
    public boolean allowsPersonalContext(
            long workspaceId, long accountId, String requestId, ConversationAudience audience) {
        String[] parts = requestId.split(":", -1);
        if (parts.length != 4
                || !parts[0].equals("slack")
                || !parts[2].startsWith("D")
                || SlackTs.toEpochMicros(parts[3]) == null) return false;
        String team = parts[1];
        // A relink must not move an earlier ask to another direct message.
        if (!team.equals(audience.teamId()) || !parts[2].equals(audience.channelId())) return false;
        var connected = teams.findActive(workspaceId).filter(active -> team.equals(active.teamId()));
        if (connected.isEmpty()) return false;

        if (identities
                .resolveActiveAccountId(workspaceId, team, audience.userId())
                .filter(linked -> linked == accountId)
                .isEmpty()) return false;
        long connectionId = connected.get().connection().connectionId();
        return grants.holdActive(accountId, workspaceId, connectionId, team, audience.userId()) instanceof Hold.Held<?>;
    }
}
