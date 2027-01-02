package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Called only after the provider adapter confirms a human sender and source consent. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackRosterIdentityResolver {
    private final GitProviderRegistry providers;
    private final MembershipRoster memberships;
    private final SlackMessageService slack;
    private final Removals removals;

    public SlackRosterIdentityResolver(
            GitProviderRegistry providers, MembershipRoster memberships, SlackMessageService slack, Removals removals) {
        this.providers = providers;
        this.memberships = memberships;
        this.slack = slack;
        this.removals = removals;
    }

    /**
     * The name of a full team member, or empty for a suppressed or ineligible sender. It asks Slack, which can wait
     * out a rate limit, so it runs with no transaction open.
     */
    public Optional<String> displayName(long workspaceId, String teamId, String subject) {
        if (teamId.isBlank() || subject.isBlank()) return Optional.empty();
        long serverId = providers.resolveServerId("SLACK", "https://slack.com");
        if (removals.isRemoved(serverId, subject, teamId)) return Optional.empty();
        return slack.humanDisplayName(workspaceId, teamId, subject);
    }

    /**
     * The workspace account of a human sender whose name Slack returned. It checks the suppression again, because it
     * can change while Slack answers.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> humanAccountId(long workspaceId, String teamId, String subject, String name) {
        long serverId = providers.resolveServerId("SLACK", "https://slack.com");
        if (removals.isRemoved(serverId, subject, teamId)) return Optional.empty();
        var person = new PersonIdentity(serverId, subject, teamId);
        return Optional.ofNullable(
                memberships.admitMembers(workspaceId, Map.of(person, name)).get(person));
    }
}
