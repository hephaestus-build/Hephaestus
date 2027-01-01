package de.tum.cit.aet.hephaestus.connections.integrations.figma.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FigmaConfig(UUID appId, String providerAccountId, boolean folders, @Nullable TokenMetadata tokenMetadata)
        implements ConnectionConfig {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public String configuredUrl() {
        return FigmaApi.ORIGIN.toASCIIString();
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.ISSUED;
    }

    @Override
    public Optional<AccountLink> accountLink() {
        return Optional.of(new AccountLink(configuredUrl(), null, null));
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }

    @Override
    public ConnectionConfig reconnected(ConnectionConfig confirmed) {
        return confirmed;
    }

    @Override
    public boolean renewsToken() {
        return true;
    }

    @Override
    public ConnectionConfig withTokenMetadata(@Nullable TokenMetadata metadata) {
        return new FigmaConfig(appId, providerAccountId, folders, metadata);
    }

    @Override
    public ConnectionConfig withNewToken() {
        return withTokenMetadata(null);
    }
}
