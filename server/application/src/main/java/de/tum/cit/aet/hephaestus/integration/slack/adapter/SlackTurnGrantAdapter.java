package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.authority.spi.PersonalContextGrants;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackTurnGrantAdapter implements ConversationTurnContextStore.SlackGrant {
    private final ConversationService conversations;
    private final ConnectionQueries connections;
    private final SlackConversationIdentityResolver identities;
    private final PersonalContextGrants grants;

    @Override
    @Transactional
    public boolean allowsPersonalContext(long workspaceId, long accountId, String requestId) {
        String[] parts = requestId.split(":", -1);
        if (parts.length != 4
                || !parts[0].equals("slack")
                || !parts[2].startsWith("D")
                || SlackTs.toEpochMicros(parts[3]) == null) return false;
        String team = parts[1];
        String channel = parts[2];
        var connection = connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(active ->
                        active.config() instanceof ConnectionConfig.SlackConfig slack && team.equals(slack.teamId()));
        if (connection.isEmpty()) return false;

        // A thread inherits the main conversation's DM. A relink must not move an earlier ask to another DM.
        var user = conversations
                .findMain(workspaceId, accountId)
                .filter(main -> team.equals(main.getSlackTeamId()) && channel.equals(main.getSlackChannelId()))
                .map(main -> main.getSlackUserId());
        if (user.isEmpty()
                || identities
                        .resolveActiveAccountId(workspaceId, team, user.get())
                        .filter(linked -> linked == accountId)
                        .isEmpty()) return false;
        return grants.holdActive(accountId, workspaceId, connection.get().id(), team, user.get())
                instanceof Hold.Held<?>;
    }
}
