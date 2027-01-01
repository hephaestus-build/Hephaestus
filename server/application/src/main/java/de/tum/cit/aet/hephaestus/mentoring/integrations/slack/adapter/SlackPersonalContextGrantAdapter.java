package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Holds a grant for the personal's authorization, and ends it with the relationship it names. A departure or an unlink
 * revokes it, and a removal of the Slack app deletes it, in the writer's own transaction. So a rejoin, a relink or a
 * reconnect needs a new choice.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackPersonalContextGrantAdapter implements PersonalContextGrants {
    private final SlackPersonalContextGrantRepository grants;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final Clock clock;
    private final EndedConnections endedConnections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<Long> holdActive(
            long accountId, long workspaceId, long connectionId, String teamId, String slackUserId) {
        int terms = SlackPersonalContextGrant.TERMS_VERSION;
        return Hold.skipped(
                grants.lockActive(workspaceId, accountId, connectionId, teamId, slackUserId, terms),
                () -> grants.isActive(workspaceId, accountId, connectionId, teamId, slackUserId, terms));
    }

    /** Every change of a workspace membership publishes this event inside its transaction. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeparture(RoleChangedEvent event) {
        Long account = event.accountId();
        Long workspace = event.workspaceId();
        if (account == null || workspace == null || event.role() != null) return;
        grants.revokeMember(workspace, account, clock.instant());
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onRemoval(ConnectionLifecycleEvent.Deactivated event) {
        if (IntegrationKind.SLACK.equals(event.kind())
                && endedConnections
                        .find(event)
                        .filter(ended -> ended.eraseAfter() != null)
                        .isPresent()) {
            grants.deleteByWorkspaceId(event.workspaceId());
        }
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUnlink(AccountSecurityChangedEvent event) {
        if (event.kind() != AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED) return;
        // An instance without a Slack provider holds no grant: a read that creates nothing.
        Optional<Long> found = providers.findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        if (found.isEmpty()) return;
        long slack = found.get();
        Set<String> linked = identities.activeLinksForAccount(event.accountId()).stream()
                .filter(link -> link.providerId() == slack)
                .map(link -> link.providerTeamId() + "/" + link.providerUserKey())
                .collect(Collectors.toSet());
        grants.findByAccountIdAndRevokedAtIsNull(event.accountId()).stream()
                .filter(grant -> !linked.contains(grant.getTeamId() + "/" + grant.getSlackUserId()))
                .forEach(grant -> grants.revoke(
                        grant.getWorkspaceId(), event.accountId(), grant.getConnectionId(), clock.instant()));
    }
}
