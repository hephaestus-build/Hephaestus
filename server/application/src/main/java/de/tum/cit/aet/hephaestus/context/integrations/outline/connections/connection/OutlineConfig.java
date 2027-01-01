package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Outline — the server host. Its webhook subscription is a row ({@code ConnectionWebhooks}). Which
 * collections are mirrored is NOT config: the
 * {@code outline.collection} registry is the single source of truth, populated post-connect
 * through the admin surface.
 *
 * <p>{@code serverUrl} is validated against the SSRF guard before any request is made.
 */
public record OutlineConfig(
        @Nullable String serverUrl, @Nullable String teamId) implements ConnectionConfig {
    public OutlineConfig {
        if (serverUrl != null) serverUrl = new ServerAddress(serverUrl).value();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public @Nullable String providerAccountId() {
        return teamId;
    }

    @Override
    public @Nullable String configuredUrl() {
        return serverUrl;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    @Override
    public Optional<AccountLink> accountLink() {
        return Optional.of(new AccountLink(serverUrl, teamId, null));
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }
}
