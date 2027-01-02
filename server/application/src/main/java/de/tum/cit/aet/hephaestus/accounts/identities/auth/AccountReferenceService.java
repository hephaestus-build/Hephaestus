package de.tum.cit.aet.hephaestus.accounts.identities.auth;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@NamedInterface("auth-reference")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AccountReferenceService {
    private final AccountIdentityQuery identities;
    private final People accounts;
    private final GitProviderRegistry providers;
    private final Removals removals;

    @Transactional(readOnly = true)
    public AccountRefDTO reference(long workspaceId, long accountId) {
        var account = accounts.find(accountId).orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        if (removals.removedAccounts(List.of(accountId)).contains(accountId)) {
            return suppressedReference(account);
        }
        var links = identities.activeLinksForAccount(accountId);
        var visibleProviders = visibleProviders(workspaceId, links);
        return describe(account, links, visibleProviders, profiles(visibleProviders));
    }

    @Transactional(readOnly = true)
    public Map<Long, AccountRefDTO> references(long workspaceId, Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Map.of();
        var pageAccounts = accounts.findAll(accountIds);
        var suppressed = removals.removedAccounts(accountIds);
        var visibleAccountIds =
                accountIds.stream().filter(id -> !suppressed.contains(id)).toList();
        var pageIdentities = identities.activeLinksForAccounts(visibleAccountIds);
        var links = pageIdentities.values().stream().flatMap(List::stream).toList();
        var visibleProviders = visibleProviders(workspaceId, links);
        var profiles = profiles(visibleProviders);
        return pageAccounts.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> suppressed.contains(entry.getKey())
                                ? suppressedReference(entry.getValue())
                                : describe(
                                        entry.getValue(),
                                        pageIdentities.getOrDefault(entry.getKey(), List.of()),
                                        visibleProviders,
                                        profiles)));
    }

    private static AccountRefDTO suppressedReference(People.AccountView account) {
        return new AccountRefDTO(Long.toString(account.id()), account.status(), null, null, List.of());
    }

    private Map<GitProviderRegistry.IdentityKey, ProviderReference.Origin> visibleProviders(
            long workspaceId, List<AccountIdentityQuery.IdentityView> links) {
        return providers.visibleOrigins(
                workspaceId, links.stream().map(AccountReferenceService::key).collect(Collectors.toSet()));
    }

    private Map<GitProviderRegistry.IdentityKey, GitProviderRegistry.IdentityProfile> profiles(
            Map<GitProviderRegistry.IdentityKey, ProviderReference.Origin> visibleProviders) {
        return visibleProviders.isEmpty() ? Map.of() : providers.profiles(visibleProviders.keySet());
    }

    private static GitProviderRegistry.IdentityKey key(AccountIdentityQuery.IdentityView link) {
        return new GitProviderRegistry.IdentityKey(link.serverId(), link.providerUserKey(), link.providerTeamId());
    }

    private AccountRefDTO describe(
            People.AccountView account,
            List<AccountIdentityQuery.IdentityView> links,
            Map<GitProviderRegistry.IdentityKey, ProviderReference.Origin> visibleProviders,
            Map<GitProviderRegistry.IdentityKey, GitProviderRegistry.IdentityProfile> mirrorProfiles) {
        var profiles = links.stream()
                .filter(identity -> visibleProviders.containsKey(key(identity)))
                .map(identity -> {
                    var profile = mirrorProfiles.get(key(identity));
                    var origin = Objects.requireNonNull(visibleProviders.get(key(identity)));
                    return new ProviderIdentityRefDTO(origin.person(
                            GitProviderRegistry.referenceId(identity, profile),
                            profile == null ? null : profile.login(),
                            profile == null ? null : profile.displayName(),
                            profile == null ? null : profile.avatarUrl()));
                })
                .toList();
        String avatar = profiles.stream()
                .map(ProviderIdentityRefDTO::reference)
                .filter(ProviderReference.Visible.class::isInstance)
                .map(ProviderReference.Visible.class::cast)
                .map(ProviderReference.Visible::avatarUrl)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        return new AccountRefDTO(
                Long.toString(account.id()), account.status(), account.displayName(), avatar, profiles);
    }
}
