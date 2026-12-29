package de.tum.cit.aet.hephaestus.accounts.auth.web;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import org.jspecify.annotations.Nullable;

/** What the provider type supports, independent of whether the operator has enabled the registration. */
public enum IdentityProviderUse {
    SIGN_IN,
    LINK_ONLY,
    DEV_SIGN_IN;

    static IdentityProviderUse of(LoginProvider.ProviderType type) {
        return type.isLinkOnly() ? LINK_ONLY : SIGN_IN;
    }

    /** The unlink guard counts identities by type even after the registration is gone. */
    static @Nullable IdentityProviderUse forIdentity(String providerType) {
        for (var type : LoginProvider.ProviderType.values()) {
            if (type.name().equals(providerType)) return of(type);
        }
        return null;
    }
}
