package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** Finds the owner of the first workspace with the bootstrap credential, before that workspace exists. */
public interface BootstrapOwnerLookup {
    IntegrationKind kind();

    /** @throws RuntimeException if the provider names no such person */
    Owner find(String token, String login);

    record Owner(
            long nativeId,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String htmlUrl) {}
}
