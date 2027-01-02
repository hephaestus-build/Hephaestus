package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves Slack identities through verified account links and workspace membership. Slack subjects are
 * team-scoped: a missing team must never broaden a lookup. Live interactions require an active account;
 * historical attribution retains its separate semantics.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConversationIdentityResolver {

    /** The server origin of a Slack identity. */
    public static final String SLACK_SERVER_URL = "https://slack.com";

    private final GitProviderRegistry gitProviderRegistry;
    private final AccountIdentityQuery accountIdentityQuery;
    private final AccountMembershipQuery workspaceMembershipQuery;
    private final AccountSummaryQuery accounts;

    public SlackConversationIdentityResolver(
            GitProviderRegistry gitProviderRegistry,
            AccountIdentityQuery accountIdentityQuery,
            AccountMembershipQuery workspaceMembershipQuery,
            AccountSummaryQuery accounts) {
        this.gitProviderRegistry = gitProviderRegistry;
        this.accountIdentityQuery = accountIdentityQuery;
        this.workspaceMembershipQuery = workspaceMembershipQuery;
        this.accounts = accounts;
    }

    public PersonIdentity nativeSubject(String teamId, String slackUserId) {
        return new PersonIdentity(gitProviderRegistry.resolveServerId("SLACK", SLACK_SERVER_URL), slackUserId, teamId);
    }

    /** The account's display name, unless an erasure suppresses the account. */
    @Transactional(readOnly = true)
    public Optional<String> displayName(long accountId) {
        return Optional.ofNullable(accounts.findAllByIds(List.of(accountId)).get(accountId))
                .map(AccountSummaryQuery.AccountSummary::displayName);
    }

    /** As {@link #displayName}, by Slack user, for the accounts that {@link #resolveLinkHolderAccountId} finds. */
    @Transactional(readOnly = true)
    public Map<String, String> linkHolderNames(String teamId, Collection<String> slackUserIds) {
        var holders = accountIdentityQuery.resolveHolderAccountIds(
                gitProviderRegistry.resolveServerId("SLACK", SLACK_SERVER_URL), slackUserIds, teamId);
        var summaries = accounts.findAllByIds(Set.copyOf(holders.values()));
        var names = new HashMap<String, String>();
        holders.forEach((slackUserId, account) -> {
            var summary = summaries.get(account);
            if (summary != null) names.put(slackUserId, summary.displayName());
        });
        return names;
    }

    /** Resolves a historical author without requiring a currently active account. */
    @Transactional(readOnly = true)
    public Optional<Long> resolveAccountId(long workspaceId, @Nullable String teamId, String slackUserId) {
        return resolveAccountIdInternal(workspaceId, teamId, slackUserId, false);
    }

    /** Live conversation admission requires an active account; historical attribution does not. */
    @Transactional(readOnly = true)
    public Optional<Long> resolveActiveAccountId(long workspaceId, @Nullable String teamId, String slackUserId) {
        return resolveAccountIdInternal(workspaceId, teamId, slackUserId, true);
    }

    /** The account that holds a Slack user's link, also after a disconnect disabled the link. */
    @Transactional(readOnly = true)
    public Optional<Long> resolveLinkHolderAccountId(@Nullable String teamId, String slackUserId) {
        if (slackUserId.isBlank() || teamId == null || teamId.isBlank()) {
            return Optional.empty();
        }
        return accountIdentityQuery.resolveHolderAccountId(
                gitProviderRegistry.resolveServerId("SLACK", SLACK_SERVER_URL), slackUserId, teamId);
    }

    private Optional<Long> resolveAccountIdInternal(
            long workspaceId, @Nullable String teamId, String slackUserId, boolean activeAccountOnly) {
        if (slackUserId.isBlank() || teamId == null || teamId.isBlank()) {
            return Optional.empty();
        }
        long slackServerId = gitProviderRegistry.resolveServerId("SLACK", SLACK_SERVER_URL);
        Optional<Long> accountId = activeAccountOnly
                ? accountIdentityQuery.resolveActiveAccountId(slackServerId, slackUserId, teamId)
                : accountIdentityQuery.resolveAccountId(slackServerId, slackUserId, teamId);
        return accountId.filter(id -> workspaceMembershipQuery.membershipsForAccount(id).stream()
                .anyMatch(view -> view.workspaceId() == workspaceId));
    }

    /** Resolves an outbound recipient through the account's provider subject and the connection's exact Slack team. */
    @Transactional(readOnly = true)
    public Optional<String> resolveSlackUserId(long accountId, @Nullable String teamId) {
        if (teamId == null || teamId.isBlank()) {
            return Optional.empty();
        }
        long slackServerId = gitProviderRegistry.resolveServerId("SLACK", SLACK_SERVER_URL);
        return accountIdentityQuery.activeLinksForAccount(accountId).stream()
                .filter(link -> link.serverId() == slackServerId)
                .filter(link -> teamId.equals(link.providerTeamId()))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .filter(subject -> !subject.isBlank())
                .filter(subject -> accountIdentityQuery
                        .resolveActiveAccountId(slackServerId, subject, teamId)
                        .filter(id -> id == accountId)
                        .isPresent())
                .findFirst();
    }
}
