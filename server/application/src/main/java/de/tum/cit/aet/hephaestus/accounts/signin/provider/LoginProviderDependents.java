package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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

    /**
     * How many active accounts have no other way to sign in than this provider. Another way is an enabled link to
     * another provider that is enabled and approved. An OpenID Connect provider counts as one even while its issuer
     * cannot be read. A link-only provider cannot sign anyone in. Passkey sign-in also requires
     * a link to a provider that still accepts sign-in.
     */
    @Transactional(readOnly = true)
    public long countAccountsWithoutOtherSignIn(String registrationId) {
        var provider = loginProviders.require(registrationId);
        if (!provider.getType().signsIn()) return 0;
        Long[] others = loginProviders.listEnabled().stream()
                .filter(other -> !other.getRegistrationId().equals(registrationId)
                        && other.getType().signsIn())
                .map(LoginProvider::getServerId)
                .toArray(Long[]::new);
        return identities.countActiveAccountsLinkedOnlyTo(provider.getServerId(), others);
    }
}
