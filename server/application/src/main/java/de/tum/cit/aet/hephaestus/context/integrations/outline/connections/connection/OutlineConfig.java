package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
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
        @JsonProperty("serverUrl") @Nullable ServerAddress server,
        @Nullable String teamId) implements ConnectionConfig {
    public OutlineConfig(@Nullable String serverUrl, @Nullable String teamId) {
        this(serverUrl == null ? null : ServerAddress.of(serverUrl), teamId);
    }

    public @Nullable String serverUrl() {
        return server == null ? null : server.value();
    }

    public static OutlineConfig withoutServer(@Nullable String teamId) {
        return new OutlineConfig((ServerAddress) null, teamId);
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
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    @Override
    public Optional<AccountLink> accountLink() {
        return Optional.of(new AccountLink(server, teamId, null));
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }
}
