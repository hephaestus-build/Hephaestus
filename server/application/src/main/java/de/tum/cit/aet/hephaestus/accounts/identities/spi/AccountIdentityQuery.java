package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The JWT subject identifies the account. Provider identities come from its verified links, not
 * from display names or upstream claims copied into the session token.
 */
public interface AccountIdentityQuery {
    /**
     * One server URL per active link of this provider type, oldest first, including duplicates.
     * Excludes team links and links without a server URL. A link needs no synced actor.
     */
    List<String> linkedServers(long accountId, IdentityProviderType type);

    /** Enabled federated identities, oldest link first; empty for a missing or unlinked account. */
    List<IdentityView> activeLinksForAccount(Long accountId);

    Map<Long, List<IdentityView>> activeLinksForAccounts(Collection<Long> accountIds);

    /**
     * Every link of each account, disabled links included, oldest first; an account without a link has no entry. A
     * restriction can name a disabled link, so a person's restriction check reads them all.
     */
    Map<Long, List<IdentityView>> linksForAccounts(Collection<Long> accountIds);

    /**
     * Resolves an enabled link by immutable provider, subject and team. Account status is not
     * checked, so this also supports historical attribution; use {@link #resolveActiveAccountId}
     * for live access. The team is part of the identity key for Slack/Outline and null for
     * GitHub/GitLab.
     */
    Optional<Long> resolveAccountId(Long serverId, String subject, @Nullable String teamId);

    /**
     * The account that holds the link of this provider, subject and team, enabled or disabled. A disconnect disables
     * the link but leaves it on its account, so an erasure that follows a person still finds them after it.
     */
    Optional<Long> resolveHolderAccountId(Long serverId, String subject, String teamId);

    /** As {@link #resolveHolderAccountId} for multiple subjects of one provider and team. A subject without a link is absent. */
    Map<String, Long> resolveHolderAccountIds(Long serverId, Collection<String> subjects, String teamId);

    /**
     * Like {@link #resolveAccountId}, but requires an active account for admission to a new
     * interaction.
     */
    Optional<Long> resolveActiveAccountId(Long serverId, String subject, @Nullable String teamId);

    /** The same active-account check for multiple subjects of one provider and team. Absent keys prove nothing. */
    Map<String, Long> resolveActiveAccountIds(Long serverId, Collection<String> subjects, @Nullable String teamId);

    record LinkedAccount(long identityId, long accountId) {}

    Map<String, LinkedAccount> activeLinks(long serverId, Collection<String> subjects, String teamId);

    /** Holds the active links until the caller commits its dependent rows. Keys are native subjects, values are link IDs. */
    Map<String, Long> holdActiveLinks(long serverId, Collection<String> subjects, String teamId);

    record IdentityView(Long identityId, Long serverId, String providerUserKey, String providerTeamId) {}
}
