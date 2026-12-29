package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The login providers that sign people in, and the identities that people hold through them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SignInProviders {

    private final LoginProviderRepository repository;
    private final IdentityRepository identities;
    private final GitProviderRegistry providerRegistry;
    private final LoginProviderClientRegistrationRepository registrationCache;
    private final AuthProperties authProperties;

    /** Link-only providers cannot prevent lockout; this names only providers that can still sign somebody in. */
    List<LoginProvider> list() {
        return repository.findByEnabledTrueOrderByDisplayNameAsc().stream()
                .filter(this::keepsSomeoneSignedIn)
                .toList();
    }

    /** A local passkey cannot replace the last connection to an enabled sign-in provider. */
    public boolean hasSignInIdentity(long accountId) {
        var providers = identityProviderIds();
        return identities.findActiveLinksByAccountIds(List.of(accountId)).stream()
                .anyMatch(link -> providers.contains(link.providerId()));
    }

    /** The identity namespaces of the providers that still accept sign-in. */
    public Set<Long> identityProviderIds() {
        return list().stream()
                .map(this::identityProviderId)
                .flatMap(Optional::stream)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The accounts with a link to the provider that no provider of {@link #list()} signs in. */
    List<Long> accountsSignedInOnlyThrough(LoginProvider closed) {
        if (!closed.getType().signsIn()) return List.of();
        Long[] signingIn = identityProviderIds().toArray(Long[]::new);
        return identityProviderId(closed)
                .map(id -> identities.findAccountsSigningInOnlyThrough(id, signingIn))
                .orElseGet(List::of);
    }

    /** Only OpenID Connect stores an identifier beside the subject. Each person's next sign-in captures it again. */
    void clearIdentifiers(LoginProvider provider) {
        if (provider.getType() == LoginProvider.ProviderType.OIDC)
            identityProviderId(provider).ifPresent(identities::clearOidcIdentifiers);
    }

    /**
     * Whether anybody can still sign in through the provider. A provider that sign-in refuses now, such as a GitLab
     * whose host left the allowed list, signs in nobody. A provider of a type that links directly (Figma) signs in a
     * connected account only. It counts while it either creates accounts or still has an active account that connected
     * it. Readiness asks another question, whether a first account can be created.
     */
    private boolean keepsSomeoneSignedIn(LoginProvider provider) {
        var type = provider.getType();
        if (type == null || !type.signsIn() || !registrationCache.isApproved(provider)) return false;
        if (!type.linksDirectly()) return true;
        return authProperties.allowsAccountCreation(provider)
                || identityProviderId(provider)
                        .map(identities::existsActiveLinkOfActiveAccount)
                        .orElse(false);
    }

    private Optional<Long> identityProviderId(LoginProvider provider) {
        return providerRegistry.findProviderId(provider.getType().name(), provider.getBaseUrl());
    }
}
