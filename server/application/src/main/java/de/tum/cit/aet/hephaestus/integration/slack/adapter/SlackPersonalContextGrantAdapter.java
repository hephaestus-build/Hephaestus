package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.authority.spi.PersonalContextGrants;
import de.tum.cit.aet.hephaestus.core.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.core.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrantRepository;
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
 * Holds a grant for the mentor's authorization, and ends it with the relationship it names. A departure or an unlink
 * revokes it in the writer's own transaction, so a rejoin or relink needs a new choice.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackPersonalContextGrantAdapter implements PersonalContextGrants {
    private final SlackPersonalContextGrantRepository grants;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final Clock clock;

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
    public void onUnlink(AccountSecurityChangedEvent event) {
        if (event.kind() != AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED) return;
        // An instance without a Slack provider holds no grant: a read that creates nothing.
        Optional<Long> found = providers.findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        if (found.isEmpty()) return;
        long slack = found.get();
        Set<String> linked = identities.activeLinksForAccount(event.accountId()).stream()
                .filter(link -> link.providerId() == slack)
                .map(link -> link.teamKey() + "/" + link.providerUserKey())
                .collect(Collectors.toSet());
        grants.findByAccountIdAndRevokedAtIsNull(event.accountId()).stream()
                .filter(grant -> !linked.contains(grant.getTeamId() + "/" + grant.getSlackUserId()))
                .forEach(grant -> grants.revoke(
                        grant.getWorkspaceId(), event.accountId(), grant.getConnectionId(), clock.instant()));
    }
}
