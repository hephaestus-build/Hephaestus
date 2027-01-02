package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Takes a person out of the stored channel members in the transaction that unlinks their Slack account. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackChannelMemberUnlinkAdapter {
    private final SlackChannelMembers members;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUnlink(AccountSecurityChangedEvent event) {
        if (event.kind() != AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED) return;
        var slack = providers
                .findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .orElse(null);
        if (slack == null) return;
        // The event names no identity, so every link that the account does not use now ends here.
        var linked = identities.activeLinksForAccount(event.accountId()).stream()
                .map(IdentityView::identityId)
                .collect(Collectors.toSet());
        var ended =
                identities
                        .linksForAccounts(List.of(event.accountId()))
                        .getOrDefault(event.accountId(), List.of())
                        .stream()
                        .filter(link -> slack.equals(link.serverId()) && !linked.contains(link.identityId()))
                        .map(link -> PersonIdentity.of(slack, link.providerUserKey(), link.providerTeamId()))
                        .toList();
        if (!ended.isEmpty()) members.removePeople(event.accountId(), ended);
    }
}
