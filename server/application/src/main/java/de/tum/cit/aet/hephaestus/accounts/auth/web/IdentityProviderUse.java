package de.tum.cit.aet.hephaestus.accounts.auth.web;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProvider;
import org.jspecify.annotations.Nullable;

/** What a registration or connected account can do. */
public enum IdentityProviderUse {
    SIGN_IN,
    LINK_ONLY,
    DEV_SIGN_IN;

    static IdentityProviderUse of(LoginProvider.ProviderType type) {
        return type.isLinkOnly() ? LINK_ONLY : SIGN_IN;
    }

    /** Workspace servers cannot supply a sign-in method, even at the address of an organization server. */
    static @Nullable IdentityProviderUse forIdentity(IdentityProviderLookup.Provider server) {
        if (server.workspaceOnly()) return LINK_ONLY;
        for (var type : LoginProvider.ProviderType.values()) {
            if (type.name().equals(server.type().name())) return of(type);
        }
        return null;
    }
}
