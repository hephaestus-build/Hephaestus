package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.IdentityAttributes;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.LinkedHashMap;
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
                        accountId, registration.providerId(), registration.loginProviderId()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> holdersOf(String providerRegistrationId, String normalizedValue, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return oidcRegistration(providerRegistrationId)
                .map(registration -> identityRepository.findIdentifierHolders(
                        registration.providerId(), registration.loginProviderId(), normalizedValue, limit))
                .orElseGet(List::of);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredIdentifier> storedIdentifiers(long accountId) {
        var issuers = new LinkedHashMap<Long, String>();
        var oidc = LoginProvider.ProviderType.OIDC;
        for (long providerId : identityRepository.findProviderIds(accountId)) {
            if (!oidc.name().equals(providerRegistry.providerTypeName(providerId))) continue;
            String issuer = providerRegistry.providerServerUrl(providerId);
            if (issuer != null) issuers.put(providerId, issuer);
        }
        if (issuers.isEmpty()) return List.of();
        return List.copyOf(identityRepository.findStoredIdentifiers(
                accountId,
                issuers.keySet().toArray(Long[]::new),
                issuers.values().toArray(String[]::new)));
    }

    private record OidcRegistration(long loginProviderId, long providerId) {}

    private Optional<OidcRegistration> oidcRegistration(String registrationId) {
        return loginProviders
                .findByRegistrationId(registrationId)
                .filter(provider -> provider.getType() == LoginProvider.ProviderType.OIDC)
                .flatMap(provider -> providerRegistry
                        .findProviderId(provider.getType().name(), provider.getBaseUrl())
                        .map(providerId -> new OidcRegistration(Objects.requireNonNull(provider.getId()), providerId)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> linkedServers(long accountId, IdentityProviderType type) {
        return activeLinks(accountId)
                .filter(link -> link.providerTeamId().isEmpty()
                        && type.name().equals(providerRegistry.providerTypeName(link.providerId())))
                .map(link -> providerRegistry.providerServerUrl(link.providerId()))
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
                                        link.providerId(),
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
    public Optional<Long> resolveAccountId(Long providerId, String subject, @Nullable String teamId) {
        if (providerId == null || subject == null || subject.isBlank()) {
            return Optional.empty();
        }
        return identityRepository
                .findActiveByProviderSubject(providerId, subject, teamId)
                .map(link -> link.getAccount().getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> resolveHolderAccountId(Long providerId, String subject, String teamId) {
        return identityRepository.findByExactKey(providerId, subject, teamId).stream()
                .findFirst()
                .map(link -> link.getAccount().getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> resolveActiveAccountId(Long providerId, String subject, @Nullable String teamId) {
        return Optional.ofNullable(
                activeOwners(providerId, List.of(subject), teamId).get(subject));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Long> resolveActiveAccountIds(
            Long providerId, Collection<String> subjects, @Nullable String teamId) {
        return activeOwners(providerId, subjects, teamId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Long> holdActiveLinks(long providerId, Collection<String> subjects, String teamId) {
        if (subjects.isEmpty()) return Map.of();
        return identityRepository.holdActiveLinks(providerId, subjects, teamId).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject, IdentityRepository.ActiveOwner::identityId));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, LinkedAccount> activeLinks(long providerId, Collection<String> subjects, String teamId) {
        if (subjects.isEmpty()) return Map.of();
        return identityRepository.findEnabledOwners(providerId, subjects, teamId, Account.Status.ACTIVE).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject,
                        owner -> new LinkedAccount(owner.identityId(), owner.accountId())));
    }

    private Map<String, Long> activeOwners(Long providerId, Collection<String> subjects, @Nullable String teamId) {
        var keys = subjects.stream().filter(key -> !key.isBlank()).distinct().toList();
        if (keys.isEmpty()) return Map.of();
        return identityRepository.findEnabledOwners(providerId, keys, teamId, Account.Status.ACTIVE).stream()
                .collect(Collectors.toUnmodifiableMap(
                        IdentityRepository.ActiveOwner::subject, IdentityRepository.ActiveOwner::accountId));
    }

    private IdentityView toView(Identity identity) {
        return new IdentityView(
                identity.getId(),
                identity.getProviderId(),
                identity.getProviderUserKey(),
                identity.getProviderTeamId());
    }
}
