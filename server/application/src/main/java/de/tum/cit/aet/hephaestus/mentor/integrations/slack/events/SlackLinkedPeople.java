package de.tum.cit.aet.hephaestus.mentor.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation.SlackConversationIdentityResolver;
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
public class SlackLinkedPeople {
    private final SlackConversationIdentityResolver subjects;
    private final AccountIdentityQuery identities;
    private final Removals removals;

    /**
     * The people among these who use Hephaestus and linked this Slack account. A removal of one of them waits until the
     * caller's transaction ends. Call it before the channel row is locked, because a removal takes the people first.
     */
    public List<String> hold(String team, Collection<String> slackUserIds) {
        if (slackUserIds.isEmpty()) return List.of();
        long provider =
                subjects.nativeSubject(team, slackUserIds.iterator().next()).providerId();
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
