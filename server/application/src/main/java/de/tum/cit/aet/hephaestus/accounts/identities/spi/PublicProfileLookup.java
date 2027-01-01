package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import org.jspecify.annotations.Nullable;

/** Resolve a public username to the stable sign-in subject before the organization has credentials. */
public interface PublicProfileLookup {
    record Profile(
            String subject,
            String username,
            @Nullable String name,
            @Nullable String avatarUrl) {}

    Profile lookup(IdentityProviderType type, String baseUrl, String username);
}
