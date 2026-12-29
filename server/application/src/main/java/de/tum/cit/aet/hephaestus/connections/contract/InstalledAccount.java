package de.tum.cit.aet.hephaestus.connections.contract;

import org.jspecify.annotations.Nullable;

/**
 * The account at a provider that installed our app, as the adapter checked it.
 *
 * @param providerId the id of the provider, which gave {@code id}
 * @param id the immutable id of the account; a login can change its holder
 */
public record InstalledAccount(
        long providerId,
        @Nullable Long id,
        @Nullable String login,
        Type type,
        @Nullable String avatarUrl,
        @Nullable String managementUrl) {
    /** Whose account it is. */
    public enum Type {
        ORGANIZATION,
        USER
    }
}
