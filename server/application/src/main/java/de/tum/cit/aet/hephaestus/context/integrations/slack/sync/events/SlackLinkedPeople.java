package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackMemberLists;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Who of a Slack team linked their Slack account. A link belongs to the account, not to a workspace. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackLinkedPeople implements SlackMemberLists.LinkedPeople {
    private final SlackConversationIdentityResolver subjects;
    private final AccountIdentityQuery identities;
    private final Removals removals;

    @Override
    public List<String> hold(String team, Collection<String> slackUserIds) {
        if (slackUserIds.isEmpty()) return List.of();
        long provider =
                subjects.nativeSubject(team, slackUserIds.iterator().next()).serverId();
        var linked = identities.resolveActiveAccountIds(provider, slackUserIds, team).keySet().stream()
                .sorted()
                .toList();
        if (!linked.isEmpty())
            removals.holdBeforeAdmission(linked.stream()
                    .map(user -> new PersonIdentity(provider, user, team))
                    .toList());
        return linked;
    }
}
