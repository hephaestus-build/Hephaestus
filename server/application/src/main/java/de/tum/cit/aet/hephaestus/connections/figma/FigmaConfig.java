package de.tum.cit.aet.hephaestus.connections.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A Figma team. This release cannot connect one. */
@NamedInterface(name = "api", propagate = false)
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
