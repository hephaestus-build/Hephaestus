package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The account at a provider that installed our app, as the adapter checked it.
 *
 * @param providerId the id of the provider, which gave {@code id}
 * @param id the immutable id of the account; a login can change its holder
 */
@NamedInterface(name = "connection", propagate = false)
public record InstalledAccount(
        long providerId,
        @Nullable Long id,
        @Nullable String login,
        AccountType type,
        @Nullable String avatarUrl) {}
