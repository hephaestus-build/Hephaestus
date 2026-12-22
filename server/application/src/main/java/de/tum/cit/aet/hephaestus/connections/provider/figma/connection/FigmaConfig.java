package de.tum.cit.aet.hephaestus.connections.provider.figma.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import org.jspecify.annotations.Nullable;

/** A Figma team. This release cannot connect one. */
public record FigmaConfig(@Nullable String teamId) implements ConnectionConfig {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public @Nullable String providerAccountId() {
        return teamId;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.NONE;
    }
}
