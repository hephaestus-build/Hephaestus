package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.AccountLink;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Outline — the server host. Its change-notification subscription is a row ({@code ConnectionHooks}). Which
 * collections are mirrored is NOT config: the
 * {@code outline_collection} registry is the single source of truth, populated post-connect
 * through the admin surface.
 *
 * <p>{@code serverUrl} is validated against the SSRF guard before any request is made.
 */
@NamedInterface(name = "api", propagate = false)
public record OutlineConfig(@Nullable String serverUrl) implements ConnectionConfig {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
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
    public Optional<AccountLink> accountLink(@Nullable String instanceKey) {
        return Optional.of(new AccountLink(serverUrl, instanceKey, null));
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }
}
