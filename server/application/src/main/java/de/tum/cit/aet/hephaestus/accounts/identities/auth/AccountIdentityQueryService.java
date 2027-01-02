package de.tum.cit.aet.hephaestus.accounts.identities.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityAttributes;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic("Identity links are user-scoped (account → Identity)")
public class AccountIdentityQueryService implements AccountIdentityQuery, IdentityAttributes {

    private final IdentityRepository identityRepository;
    private final LoginProviderRepository loginProviders;
    private final GitProviderRegistry providerRegistry;

    public AccountIdentityQueryService(
            IdentityRepository identityRepository,
            LoginProviderRepository loginProviders,
            GitProviderRegistry providerRegistry) {
        this.identityRepository = identityRepository;
        this.loginProviders = loginProviders;
        this.providerRegistry = providerRegistry;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> identifierOf(long accountId, String providerRegistrationId) {
        return oidcRegistration(providerRegistrationId)
                .flatMap(registration -> identityRepository.findIdentifier(
                        accountId, registration.serverId(), registration.loginProviderId()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> holdersOf(String providerRegistrationId, String normalizedValue, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return oidcRegistration(providerRegistrationId)
                .map(registration -> identityRepository.findIdentifierHolders(
                        registration.serverId(), registration.loginProviderId(), normalizedValue, limit))
                .orElseGet(List::of);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredIdentifier> storedIdentifiers(long accountId) {
        return List.copyOf(identityRepository.findStoredIdentifiers(accountId));
    }

    private record OidcRegistration(long loginProviderId, long serverId) {}

    private Optional<OidcRegistration> oidcRegistration(String registrationId) {
        return loginProviders
                .findByRegistrationId(registrationId)
                .filter(provider -> provider.getType() == LoginProvider.ProviderType.OIDC)
                .map(provider ->
                        new OidcRegistration(Objects.requireNonNull(provider.getId()), provider.getServerId()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> linkedServers(long accountId, IdentityProviderType type) {
        return activeLinks(accountId)
                .filter(link -> link.providerTeamId().isEmpty()
                        && type.name().equals(providerRegistry.providerTypeName(link.serverId())))
                .map(link -> providerRegistry.providerServerUrl(link.serverId()))
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IdentityView> activeLinksForAccount(Long accountId) {
        if (accountId == null) {
            return List.of();
        }
        return activeLinks(accountId).toList();
    }

    private Stream<IdentityView> activeLinks(long accountId) {
        return identityRepository.findActiveByAccountId(accountId).stream().map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, List<IdentityView>> activeLinksForAccounts(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Map.of();
        return identityRepository.findActiveLinksByAccountIds(accountIds).stream()
                .collect(Collectors.groupingBy(
                        IdentityRepository.ActiveLink::accountId,
                        Collectors.mapping(
                                link -> new IdentityView(
                                        link.identityId(),
                                        link.serverId(),
                                        link.providerUserKey(),
                                        link.providerTeamId()),
                                Collectors.toList())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, List<IdentityView>> linksForAccounts(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Map.of();
        return identityRepository.findByAccountIds(accountIds).stream()
                .collect(Collectors.groupingBy(
                        identity -> Objects.requireNonNull(identity.getAccount().getId()),
                        Collectors.mapping(this::toView, Collectors.toList())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> resolveAccountId(Long serverId, String subject, @Nullable String teamId) {
        if (serverId == null || subject == null || subject.isBlank()) {
            return Optional.empty();
        }
        return identityRepository
                .findActiveByProviderSubject(serverId, subject, teamId)
                .map(link -> link.getAccount().getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> resolveHolderAccountId(Long serverId, String subject, String teamId) {
        return Optional.ofNullable(holders(serverId, List.of(subject), teamId).get(subject));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Long> resolveHolderAccountIds(Long serverId, Collection<String> subjects, String teamId) {
        return holders(serverId, subjects, teamId);
    }

    private Map<String, Long> holders(long serverId, Collection<String> subjects, String teamId) {
        if (subjects.isEmpty()) return Map.of();
        return identityRepository.findHolders(serverId, subjects, teamId).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.Holder::subject,
                        IdentityRepository.Holder::accountId,
                        (preferred, other) -> preferred));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> resolveActiveAccountId(Long serverId, String subject, @Nullable String teamId) {
        return Optional.ofNullable(
                activeOwners(serverId, List.of(subject), teamId).get(subject));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Long> resolveActiveAccountIds(
            Long serverId, Collection<String> subjects, @Nullable String teamId) {
        return activeOwners(serverId, subjects, teamId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Long> holdActiveLinks(long serverId, Collection<String> subjects, String teamId) {
        if (subjects.isEmpty()) return Map.of();
        return identityRepository.holdActiveLinks(serverId, subjects, teamId).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject, IdentityRepository.ActiveOwner::identityId));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, LinkedAccount> activeLinks(long serverId, Collection<String> subjects, String teamId) {
        if (subjects.isEmpty()) return Map.of();
        return identityRepository.findEnabledOwners(serverId, subjects, teamId, Account.Status.ACTIVE).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject,
                        owner -> new LinkedAccount(owner.identityId(), owner.accountId())));
    }

    private Map<String, Long> activeOwners(Long serverId, Collection<String> subjects, @Nullable String teamId) {
        var keys = subjects.stream().filter(key -> !key.isBlank()).distinct().toList();
        if (keys.isEmpty()) return Map.of();
        return identityRepository.findEnabledOwners(serverId, keys, teamId, Account.Status.ACTIVE).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject, IdentityRepository.ActiveOwner::accountId));
    }

    private IdentityView toView(Identity identity) {
        return new IdentityView(
                identity.getId(), identity.getServerId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }
}
