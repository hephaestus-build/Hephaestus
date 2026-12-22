package de.tum.cit.aet.hephaestus.connections.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import org.springframework.modulith.NamedInterface;

/** Figma has no provider installation. */
@NamedInterface(name = "api", propagate = false)
public record FigmaConfig() implements ConnectionConfig {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.NONE;
    }
}
