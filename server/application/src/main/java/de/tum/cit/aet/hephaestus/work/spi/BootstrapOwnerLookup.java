package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** Finds the owner of the first workspace with the bootstrap credential, before that workspace exists. */
public interface BootstrapOwnerLookup {
    IntegrationKind kind();

    /**
     * @param serverUrl the server that confirmed the credential
     * @param account the account that the workspace follows
     * @throws RuntimeException if the provider names no such person, or does not answer
     */
    Owner find(String serverUrl, String token, String account);

    /** @param bot null if the provider does not say it */
    record Owner(
            long nativeId,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String htmlUrl,
            @Nullable Boolean bot) {}
}
