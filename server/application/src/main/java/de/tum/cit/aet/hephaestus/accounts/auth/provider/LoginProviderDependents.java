package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Counts the accounts that depend on one login provider. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LoginProviderDependents {

    private final LoginProviderService loginProviders;
    private final IdentityRepository identities;
    private final GitProviderRegistry providerRegistry;

    /**
     * How many active accounts have no other way to sign in than this provider. Another way is an enabled link to
     * another provider that is enabled and approved. An OpenID Connect provider counts as one even while its issuer
     * cannot be read. A link-only provider is none, and neither is a passkey: it only confirms an account that is
     * signed in already.
     */
    @Transactional(readOnly = true)
    public long countAccountsWithoutOtherSignIn(String registrationId) {
        Optional<Long> namespace = signInNamespace(loginProviders.require(registrationId));
        if (namespace.isEmpty()) return 0;
        Long[] others = loginProviders.listEnabled().stream()
                .filter(other -> !other.getRegistrationId().equals(registrationId))
                .flatMap(other -> signInNamespace(other).stream())
                .toArray(Long[]::new);
        return identities.countActiveAccountsLinkedOnlyTo(namespace.get(), others);
    }

    /** The namespace of the identities that sign in through the provider; empty while none exists. */
    private Optional<Long> signInNamespace(LoginProvider provider) {
        if (!provider.getType().signsIn()) return Optional.empty();
        return providerRegistry.findProviderId(provider.getType().name(), provider.getBaseUrl());
    }
}
