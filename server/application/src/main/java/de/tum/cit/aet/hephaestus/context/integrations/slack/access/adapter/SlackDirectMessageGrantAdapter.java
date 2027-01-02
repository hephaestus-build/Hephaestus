package de.tum.cit.aet.hephaestus.context.integrations.slack.access.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectMessagePermission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class SlackDirectMessageGrantAdapter implements DirectMessagePermission {
    private final SlackDirectMessageGrants grants;
    private final AccountIdentityQuery identities;
    private final MessageTeams teams;
    private final AccountMembershipQuery members;
    private final EndedConnections endedConnections;
    private final GitProviderRegistry providers;
    private final ActorPlaces places;

    @Override
    @Transactional
    public Optional<Recipient> recipient(long workspaceId, long accountId) {
        return grants.find(workspaceId, accountId).flatMap(grant -> {
            var team =
                    teams.findUse(workspaceId, grant.connectionId()).allowed().orElse(null);
            if (team == null) return Optional.empty();
            var bot = team.botUserId();
            if (bot == null) return Optional.empty();
            return providers
                    .findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL)
                    .map(server ->
                            new Principal(workspaceId, grant.connectionId(), server, "slack", team.teamId(), bot))
                    .filter(owner -> allowed(owner, accountId, grant.slackUserId()))
                    .map(owner -> new Recipient(owner, grant.slackUserId()));
        });
    }

    @Override
    @Transactional
    public boolean allows(Principal owner, long accountId, String subject) {
        return allowed(owner, accountId, subject);
    }

    private boolean allowed(Principal owner, long accountId, String subject) {
        return owner.integration().equals("slack")
                && !owner.account().equals(subject)
                && teams.findUse(owner.workspace(), owner.connection())
                        .allowed()
                        .filter(team -> team.teamId().equals(owner.team())
                                && owner.account().equals(team.botUserId()))
                        .isPresent()
                && members.isActiveMember(owner.workspace(), accountId)
                && identities
                        .resolveActiveAccountId(owner.server(), subject, owner.team())
                        .filter(account -> account == accountId)
                        .isPresent()
                && grants.hold(owner.workspace(), accountId, owner.connection(), subject);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeparture(RoleChangedEvent event) {
        Long account = event.accountId();
        Long workspace = event.workspaceId();
        if (account == null || workspace == null || event.role() != null) return;
        grants.revokeMember(workspace, account);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onRemoval(ConnectionLifecycleEvent.Deactivated event) {
        if (IntegrationKind.SLACK.equals(event.kind())
                && endedConnections.find(event).isPresent())
            grants.disconnect(event.workspaceId(), event.connectionId());
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUnlink(AccountSecurityChangedEvent event) {
        if (event.kind() != AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED) return;
        var provider = providers.findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        var linked = identities.activeLinksForAccount(event.accountId());
        var granted = grants.findByAccountId(event.accountId());
        // The account spans workspaces, and each connection opens only in its own.
        var connected = new HashMap<Long, Optional<MessageTeam>>();
        places.inOwnWorkspaces(
                granted.stream()
                        .map(SlackDirectMessageGrants.Grant::workspaceId)
                        .toList(),
                workspace -> connected.put(workspace, teams.findActive(workspace)));
        for (var grant : granted) {
            var active = connected
                    .getOrDefault(grant.workspaceId(), Optional.empty())
                    .filter(team -> team.connection().connectionId() == grant.connectionId());
            if (active.isEmpty()
                    || linked.stream()
                            .noneMatch(link -> grant.slackUserId().equals(link.providerUserKey())
                                    && active.orElseThrow().teamId().equals(link.providerTeamId())
                                    && provider.filter(link.serverId()::equals).isPresent())) {
                grants.revokeUnlinked(event.accountId(), grant);
            }
        }
    }
}
