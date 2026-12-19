package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.authority.spi.PersonalContextGrants;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAudience;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackTurnGrantAdapter implements ConversationTurnContextStore.PersonalContextGrant {
    private final ConnectionQueries connections;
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
        var connection = connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(active ->
                        active.config() instanceof ConnectionConfig.SlackConfig slack && team.equals(slack.teamId()));
        if (connection.isEmpty()) return false;

        if (identities
                .resolveActiveAccountId(workspaceId, team, audience.userId())
                .filter(linked -> linked == accountId)
                .isEmpty()) return false;
        return grants.holdActive(accountId, workspaceId, connection.get().id(), team, audience.userId())
                instanceof Hold.Held<?>;
    }
}
